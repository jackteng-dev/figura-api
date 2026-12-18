package dev.jackteng.figura.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Maintenance read-only mode (item B, prerequisite of CD hold automation).
 * <p>While read-only, the HTTP filter rejects every database-writing request with 503 {@code MAINTENANCE_READ_ONLY} and every
 * scheduled job skips its run, so the data fingerprint stays unchanged during a deployment. State lives in memory only:
 * switching never restarts the API and never writes to the database.</p>
 * <ul>
 * <li>{@code shop.maintenance.read-only.enabled=true}: read-only from start-up with no time limit (until switched off).</li>
 * <li>{@code SHOP_MAINTENANCE_READ_ONLY_AT_START=true}: read-only from start-up for {@code shop.maintenance.read-only.start-ttl-minutes}
 *     (default 45); the CD switches it off after its checks.</li>
 * <li>A timed read-only period ends by itself when its TTL expires (WARN log), so an interrupted deployment never leaves the
 *     site read-only.</li>
 * </ul>
 * Jobs call {@link #beginJob}/{@link #endJob}; {@link #status()} reports whether every job is idle and how many write
 * requests and job runs are still in flight, which the CD polls before taking the fingerprint.
 */
@Component
public class MaintenanceMode {
    private static final Logger log = LoggerFactory.getLogger(MaintenanceMode.class);
    public static final String ERROR_CODE = "MAINTENANCE_READ_ONLY";

    /** Every scheduled job that may write to the database ({@code ClassName.method}); a test checks this against all @Scheduled methods. */
    public static final List<String> JOBS = List.of(
            "DemoCustomerSeeder.heal", "AiIndexJob.runOnce", "FxAutoUpdater.scheduled", "ImageCleanupService.run", "ImportJob.run",
            "LoyaltyJob.run", "ModelCleanupService.run", "NotificationJob.run", "OrderExpiryJob.run", "PreorderExpiryJob.run",
            "PrivacyService.expireExports", "PrivacyService.retentionJob", "ProductAlertJob.run", "PushJob.run",
            "RecommendationService.run", "SandboxDemoService.scheduledCleanup", "WarehouseReminderJob.run");

    public record Worker(boolean running, int runningCount, Instant lastStartedAt, Instant lastFinishedAt, Instant lastSkippedAt) {}
    private record State(boolean readOnly, String source, Instant since, Instant until) {}

    private final Clock clock;
    private final int maxTtlMinutes;
    private volatile State state;
    private final boolean startedReadOnly;
    private final Map<String, Worker> workers = new ConcurrentHashMap<>();
    private final AtomicInteger activeRequests = new AtomicInteger();

    @org.springframework.beans.factory.annotation.Autowired
    public MaintenanceMode(@Value("${shop.maintenance.read-only.enabled:false}") boolean configured,
                           @Value("${SHOP_MAINTENANCE_READ_ONLY_AT_START:false}") boolean atStart,
                           @Value("${shop.maintenance.read-only.start-ttl-minutes:45}") int startTtlMinutes,
                           @Value("${shop.maintenance.read-only.max-ttl-minutes:240}") int maxTtlMinutes) {
        this(Clock.systemUTC(), configured, atStart, startTtlMinutes, maxTtlMinutes);
    }
    MaintenanceMode(Clock clock, boolean configured, boolean atStart, int startTtlMinutes, int maxTtlMinutes) {
        this.clock = clock; this.maxTtlMinutes = Math.max(1, maxTtlMinutes);
        for (String job : JOBS) workers.put(job, new Worker(false, 0, null, null, null));
        Instant now = clock.instant();
        if (configured) state = new State(true, "CONFIG", now, null);
        else if (atStart) state = new State(true, "STARTUP", now, now.plus(Math.min(Math.max(1, startTtlMinutes), this.maxTtlMinutes), ChronoUnit.MINUTES));
        else state = new State(false, null, null, null);
        startedReadOnly = state.readOnly();
        if (state.readOnly()) log.warn("維護唯讀模式於啟動時開啟（來源 {}，到期 {}）", state.source(), state.until() == null ? "無" : state.until());
    }

    /** True while read-only; a timed period that has expired is switched off here (once, with a WARN log). */
    /** Read-only requested at start-up (configured or SHOP_MAINTENANCE_READ_ONLY_AT_START). */
    public boolean startedReadOnly() { return startedReadOnly; }

    public boolean readOnly() {
        State s = state;
        if (!s.readOnly()) return false;
        if (s.until() != null && !clock.instant().isBefore(s.until())) {
            synchronized (this) {
                if (state == s) {
                    state = new State(false, null, null, null);
                    log.warn("維護唯讀模式已逾時自動解除（來源 {}，開始 {}，到期 {}）", s.source(), s.since(), s.until());
                }
            }
            return state.readOnly();
        }
        return true;
    }
    /** Seconds until a timed read-only period ends; null when not read-only or not timed. */
    public Long remainingSeconds() {
        if (!readOnly()) return null;
        State s = state;
        return s.until() == null ? null : Math.max(0, ChronoUnit.SECONDS.between(clock.instant(), s.until()));
    }

    /** Switches read-only on for {@code ttlMinutes} (1–max). Replaces any current period. */
    public synchronized void on(int ttlMinutes, String source) {
        // Synchronized with admitWrite()/beginJob(): after this returns, status() counts every admitted request and job.
        if (ttlMinutes < 1 || ttlMinutes > maxTtlMinutes) throw new IllegalArgumentException("ttlMinutes 需介於 1–" + maxTtlMinutes);
        Instant now = clock.instant();
        state = new State(true, source, now, now.plus(ttlMinutes, ChronoUnit.MINUTES));
        log.warn("維護唯讀模式開啟（來源 {}，{} 分鐘後自動解除）", source, ttlMinutes);
    }
    public synchronized void off(String source) {
        boolean was = state.readOnly();
        state = new State(false, null, null, null);
        if (was) log.warn("維護唯讀模式關閉（來源 {}）", source);
    }

    // ---------------------------------------------------------------- jobs
    /**
     * Call first in a scheduled job: false (skip this run) while read-only; otherwise marks the job running.
     * Synchronized with {@link #on}: once on() returns, no job can still be admitted, and every admitted run is counted.
     */
    public synchronized boolean beginJob(String name) {
        if (readOnly()) {
            workers.compute(name, (k, w) -> w == null ? new Worker(false, 0, null, null, clock.instant())
                    : new Worker(w.runningCount() > 0, w.runningCount(), w.lastStartedAt(), w.lastFinishedAt(), clock.instant()));
            return false;
        }
        workers.compute(name, (k, w) -> w == null ? new Worker(true, 1, clock.instant(), null, null)
                : new Worker(true, w.runningCount() + 1, clock.instant(), w.lastFinishedAt(), w.lastSkippedAt()));
        return true;
    }
    /** Call in {@code finally} after a run that {@link #beginJob} allowed. */
    public void endJob(String name) {
        workers.computeIfPresent(name, (k, w) -> {
            int n = Math.max(0, w.runningCount() - 1);
            return new Worker(n > 0, n, w.lastStartedAt(), clock.instant(), w.lastSkippedAt());
        });
    }
    /** Null-safe helpers for beans that may be constructed without the mode (unit tests). */
    public static boolean begin(MaintenanceMode mode, String name) { return mode == null || mode.beginJob(name); }
    public static void end(MaintenanceMode mode, String name) { if (mode != null) mode.endJob(name); }
    public Map<String, Worker> workers() { return new TreeMap<>(workers); }

    // ---------------------------------------------------------------- write requests in flight
    /** Admits and counts a write request atomically with respect to {@link #on}; false while read-only. */
    synchronized boolean admitWrite() {
        if (readOnly()) return false;
        activeRequests.incrementAndGet();
        return true;
    }
    void exitWrite() { activeRequests.decrementAndGet(); }

    public Map<String, Object> status() {
        boolean ro = readOnly(); State s = state;
        var w = workers();
        int runningJobs = w.values().stream().mapToInt(Worker::runningCount).sum();
        var out = new LinkedHashMap<String, Object>();
        out.put("readOnly", ro);
        out.put("source", ro ? s.source() : null);
        out.put("since", ro ? s.since() : null);
        out.put("until", ro ? s.until() : null);
        out.put("remainingSeconds", remainingSeconds());
        out.put("activeWriteRequests", activeRequests.get());
        out.put("runningJobs", runningJobs);
        out.put("idle", runningJobs == 0 && activeRequests.get() == 0);
        out.put("workers", w);
        return out;
    }
}
