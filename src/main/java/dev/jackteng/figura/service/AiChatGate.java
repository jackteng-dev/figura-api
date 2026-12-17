package dev.jackteng.figura.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Bounds text generation against a remote (possibly offline) GPU host so request threads never pile up:
 * at most {@code shop.ai.chat-max-concurrency} (default 2) calls run, at most {@code shop.ai.chat-max-queue} (default 4)
 * wait, each for at most {@code shop.ai.chat-queue-timeout} (default 10s). Beyond the queue: 429 at once.
 */
@Component
public class AiChatGate {
    /** Too many generation requests waiting; maps to 429. */
    public static final class Busy extends IllegalStateException { public Busy() { super("AI busy"); } }
    private final Semaphore running; private final int permits, maxQueue; private final long queueMillis;
    private final AtomicInteger waiting = new AtomicInteger();
    public AiChatGate(@Value("${shop.ai.chat-max-concurrency:2}") int concurrency, @Value("${shop.ai.chat-max-queue:4}") int maxQueue,
                      @Value("${shop.ai.chat-queue-timeout:10s}") java.time.Duration queueTimeout) {
        if (concurrency < 1 || concurrency > 64 || maxQueue < 0 || maxQueue > 256) throw new IllegalArgumentException("Invalid AI chat limits");
        this.permits = concurrency; this.running = new Semaphore(concurrency, true); this.maxQueue = maxQueue; this.queueMillis = Math.max(0, queueTimeout.toMillis());
    }
    public <T> T run(Supplier<T> call) {
        if (!running.tryAcquire()) {
            if (waiting.incrementAndGet() > maxQueue) { waiting.decrementAndGet(); throw new Busy(); }
            try { if (!running.tryAcquire(queueMillis, TimeUnit.MILLISECONDS)) throw new Busy(); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException("AI unavailable"); }
            finally { waiting.decrementAndGet(); }
        }
        try { return call.get(); } finally { running.release(); }
    }
    public int running() { return permits - running.availablePermits(); }
    public int waiting() { return waiting.get(); }
}
