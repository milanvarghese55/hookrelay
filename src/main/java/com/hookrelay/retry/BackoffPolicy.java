package com.hookrelay.retry;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Capped exponential backoff with full jitter.
 * delay = random(0, min(cap, base * 2^attemptIndex))
 */
public final class BackoffPolicy {

    private final long baseMs;
    private final long capMs;

    public BackoffPolicy(long baseMs, long capMs) {
        if (baseMs <= 0 || capMs <= 0) {
            throw new IllegalArgumentException("baseMs and capMs must be positive");
        }
        this.baseMs = baseMs;
        this.capMs = capMs;
    }

    public long exponentialCapMs(int attemptIndex) {
        int shift = Math.max(0, Math.min(attemptIndex, 30));
        long exp = baseMs * (1L << shift);
        if (exp < 0) {
            return capMs;
        }
        return Math.min(capMs, exp);
    }

    public long fullJitterMs(int attemptIndex) {
        return fullJitterMs(attemptIndex, ThreadLocalRandom.current().nextDouble());
    }

    public long fullJitterMs(int attemptIndex, double random01) {
        long ceiling = exponentialCapMs(attemptIndex);
        double clamped = Math.min(1.0, Math.max(0.0, random01));
        return Math.round(clamped * ceiling);
    }

    public long delayMs(int attemptIndex, Long retryAfterMs) {
        if (retryAfterMs != null && retryAfterMs > 0) {
            return Math.min(capMs, retryAfterMs);
        }
        return fullJitterMs(attemptIndex);
    }

    public long baseMs() {
        return baseMs;
    }

    public long capMs() {
        return capMs;
    }
}
