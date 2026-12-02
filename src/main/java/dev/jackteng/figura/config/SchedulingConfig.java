package dev.jackteng.figura.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Enables @Scheduled processing unconditionally. Previously it was only switched on by optional jobs
 * (order expiry, imports, notifications...), so with those flags off the AI index worker and the other always-present
 * jobs silently never ran. Each feature job checks its own flag before doing work; the exception is the sandbox
 * cleanup, which by design always removes expired sandbox accounts (with orders.expiry-enabled=true, as in the demo
 * profile, scheduling was already on, so behaviour there is unchanged).
 */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
