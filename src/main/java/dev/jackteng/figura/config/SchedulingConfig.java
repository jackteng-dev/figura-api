package dev.jackteng.figura.config;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.Trigger;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.scheduling.support.ScheduledMethodRunnable;
import org.springframework.util.ClassUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ScheduledFuture;

/**
 * Enables @Scheduled processing unconditionally. Previously it was only switched on by optional jobs
 * (order expiry, imports, notifications...), so with those flags off the AI index worker and the other always-present
 * jobs silently never ran. Each feature job checks its own flag before doing work; the exception is the sandbox
 * cleanup, which by design always removes expired sandbox accounts (with orders.expiry-enabled=true, as in the demo
 * profile, scheduling was already on, so behaviour there is unchanged).
 * <p>Item B: every @Scheduled method runs through {@link MaintenanceMode#beginJob}/{@link MaintenanceMode#endJob}
 * (job name {@code ClassName.method}), so maintenance read-only mode pauses all of them with one switch, including
 * jobs added later.</p>
 */
@Configuration
@EnableScheduling
public class SchedulingConfig implements SchedulingConfigurer, org.springframework.beans.factory.DisposableBean {
    private final MaintenanceMode maintenance;
    private final ObjectProvider<TaskScheduler> boot;
    private ThreadPoolTaskScheduler fallback;
    public SchedulingConfig(MaintenanceMode maintenance, ObjectProvider<TaskScheduler> boot) { this.maintenance = maintenance; this.boot = boot; }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        // Boot's auto-configured scheduler (platform or virtual threads, spring.task.scheduling.*); a managed fallback otherwise.
        TaskScheduler delegate = boot.getIfUnique(() -> {
            fallback = new ThreadPoolTaskScheduler(); fallback.setThreadNamePrefix("scheduling-"); fallback.initialize(); return fallback;
        });
        registrar.setTaskScheduler(new Guarded(delegate, maintenance));
    }
    @Override public void destroy() { if (fallback != null) fallback.shutdown(); }

    /** The guard applied to every @Scheduled method (also used by tests to run a job exactly as the scheduler would). */
    public static Runnable guard(Runnable task, MaintenanceMode mode) { return new Guarded(null, mode).wrap(task); }

    public static String jobName(ScheduledMethodRunnable r) {
        return ClassUtils.getUserClass(r.getTarget()).getSimpleName() + "." + r.getMethod().getName();
    }

    /** Wraps @Scheduled method runnables with the maintenance guard; other runnables pass through unchanged. */
    static final class Guarded implements TaskScheduler {
        private final TaskScheduler d; private final MaintenanceMode mode;
        Guarded(TaskScheduler d, MaintenanceMode mode) { this.d = d; this.mode = mode; }
        Runnable wrap(Runnable r) {
            if (!(r instanceof ScheduledMethodRunnable m)) return r;
            String name = jobName(m);
            return () -> {
                if (!mode.beginJob(name)) return;
                try { r.run(); } finally { mode.endJob(name); }
            };
        }
        @Override public Clock getClock() { return d.getClock(); }
        @Override public ScheduledFuture<?> schedule(Runnable task, Trigger trigger) { return d.schedule(wrap(task), trigger); }
        @Override public ScheduledFuture<?> schedule(Runnable task, Instant startTime) { return d.schedule(wrap(task), startTime); }
        @Override public ScheduledFuture<?> scheduleAtFixedRate(Runnable task, Instant startTime, Duration period) { return d.scheduleAtFixedRate(wrap(task), startTime, period); }
        @Override public ScheduledFuture<?> scheduleAtFixedRate(Runnable task, Duration period) { return d.scheduleAtFixedRate(wrap(task), period); }
        @Override public ScheduledFuture<?> scheduleWithFixedDelay(Runnable task, Instant startTime, Duration delay) { return d.scheduleWithFixedDelay(wrap(task), startTime, delay); }
        @Override public ScheduledFuture<?> scheduleWithFixedDelay(Runnable task, Duration delay) { return d.scheduleWithFixedDelay(wrap(task), delay); }
    }
}
