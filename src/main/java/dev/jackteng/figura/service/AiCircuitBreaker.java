package dev.jackteng.figura.service;

import java.time.Clock;
import java.time.Instant;

/**
 * Single-process breaker per role. Failure messages never contain model input or output.
 * <ul>
 * <li>Closed: 3 consecutive failures (connection, timeout, bad status) open it for 60 seconds.</li>
 * <li>Open: every call fails immediately ({@link #check}), without a network request.</li>
 * <li>Half-open (after the 60 seconds): exactly one probe call is let through; its success closes the breaker,
 *     its failure opens it again for another 60 seconds. Other calls keep failing fast while the probe runs.</li>
 * </ul>
 * Each admission carries the current epoch ({@link #check} returns it). Tripping and starting a probe advance the epoch,
 * so a slow call admitted earlier cannot close an open breaker or settle someone else's probe when it finally completes.
 */
public final class AiCircuitBreaker {
    public static final int THRESHOLD = 3;
    public static final long OPEN_SECONDS = 60;
    private final Clock clock;
    private int failures;
    private long epoch;
    private Instant until = Instant.MIN;
    private boolean tripped, probing;
    public AiCircuitBreaker() { this(Clock.systemUTC()); }
    public AiCircuitBreaker(Clock clock) { this.clock = clock; }
    /** True while calls are refused: open, or half-open with the single probe already in flight. */
    public synchronized boolean open() { return clock.instant().isBefore(until) || tripped && probing; }
    /** Throws at once when refused; otherwise returns the admission epoch. In half-open state the first caller becomes the probe. */
    public synchronized long check() {
        if (clock.instant().isBefore(until)) throw new IllegalStateException("AI unavailable");
        if (tripped) { if (probing) throw new IllegalStateException("AI unavailable"); probing = true; epoch++; }
        return epoch;
    }
    public synchronized void success(long admitted) {
        if (admitted != epoch) return;                       // stale completion
        failures = 0; tripped = false; probing = false; until = Instant.MIN;
    }
    public synchronized void failure(long admitted) {
        if (admitted != epoch) return;                       // stale completion
        if (tripped) { probing = false; epoch++; until = clock.instant().plusSeconds(OPEN_SECONDS); return; }   // failed probe
        if (++failures >= THRESHOLD) { tripped = true; failures = 0; epoch++; until = clock.instant().plusSeconds(OPEN_SECONDS); }
    }
    /** Completion of a call admitted in the current epoch (tests and simple callers). */
    public synchronized void success() { success(epoch); }
    public synchronized void failure() { failure(epoch); }
}
