package dev.jackteng.figura.service;

import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** Item C: bounded text generation (running + waiting) and the half-open breaker. */
class AiChatGateTest {
    static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-17T00:00:00Z");
        public ZoneId getZone() { return ZoneOffset.UTC; } public Clock withZone(ZoneId z) { return this; } public Instant instant() { return now; }
    }

    @Test void fullQueueIsBusyAtOnceAndWaitersAreBounded() throws Exception {
        var gate = new AiChatGate(1, 1, Duration.ofSeconds(5));
        var release = new CountDownLatch(1); var started = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> gate.run(() -> { started.countDown(); await(release); return "a"; }));
            started.await();
            var second = pool.submit(() -> gate.run(() -> "b"));   // waits in the queue
            long deadline = System.currentTimeMillis() + 2000; while (gate.waiting() < 1 && System.currentTimeMillis() < deadline) Thread.sleep(10);
            assertEquals(1, gate.running()); assertEquals(1, gate.waiting());
            long t = System.nanoTime();
            assertThrows(AiChatGate.Busy.class, () -> gate.run(() -> "c"), "queue full: 429 without waiting");
            assertTrue(System.nanoTime() - t < 100_000_000L);
            release.countDown();
            assertEquals("a", first.get(2, TimeUnit.SECONDS)); assertEquals("b", second.get(2, TimeUnit.SECONDS));
            assertEquals(0, gate.running()); assertEquals(0, gate.waiting());
        } finally { pool.shutdownNow(); }
    }
    @Test void waitingLongerThanTheQueueTimeoutIsBusy() throws Exception {
        var gate = new AiChatGate(1, 4, Duration.ofMillis(50)); var release = new CountDownLatch(1); var started = new CountDownLatch(1);
        var pool = Executors.newSingleThreadExecutor();
        try {
            pool.submit(() -> gate.run(() -> { started.countDown(); await(release); return 1; }));
            started.await();
            assertThrows(AiChatGate.Busy.class, () -> gate.run(() -> 2));
            assertEquals(0, gate.waiting());
        } finally { release.countDown(); pool.shutdownNow(); }
        assertThrows(IllegalArgumentException.class, () -> new AiChatGate(0, 4, Duration.ofSeconds(1)));
    }
    @Test void halfOpenLetsExactlyOneProbeThrough() {
        var clock = new MutableClock(); var b = new AiCircuitBreaker(clock);
        for (int i = 0; i < 3; i++) b.failure();
        assertTrue(b.open()); assertThrows(IllegalStateException.class, b::check);
        clock.now = clock.now.plusSeconds(60);
        assertFalse(b.open(), "half-open: one probe allowed");
        b.check();                                             // this caller is the probe
        assertTrue(b.open()); assertThrows(IllegalStateException.class, b::check, "others fail fast while the probe runs");
        b.failure();                                           // probe failed: open again for 60 s
        assertTrue(b.open()); clock.now = clock.now.plusSeconds(59); assertTrue(b.open());
        clock.now = clock.now.plusSeconds(1); b.check(); b.success();
        assertFalse(b.open()); b.check(); b.check();          // closed: normal again
        b.failure(); b.failure(); assertFalse(b.open(), "a fresh count of 3 is needed after recovery");
    }
    @Test void staleCompletionsCannotCloseAnOpenBreakerOrSettleAProbe() {
        var clock = new MutableClock(); var b = new AiCircuitBreaker(clock);
        long slow = b.check();                                  // a slow call admitted while closed
        for (int i = 0; i < 3; i++) b.failure(b.check());      // three others fail: open
        assertTrue(b.open());
        b.success(slow);                                        // the slow call finally succeeds
        assertTrue(b.open(), "a stale success does not cancel the open period");
        clock.now = clock.now.plusSeconds(60);
        long probe = b.check();
        b.failure(slow); b.success(slow);                       // stale completions during the probe
        assertTrue(b.open(), "the probe is still the only one deciding");
        b.success(probe); assertFalse(b.open());
    }
    private static void await(CountDownLatch l) { try { l.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
}
