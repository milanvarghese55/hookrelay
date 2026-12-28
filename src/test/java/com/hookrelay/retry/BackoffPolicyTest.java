package com.hookrelay.retry;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackoffPolicyTest {

    private final BackoffPolicy policy = new BackoffPolicy(1000, 8000);

    @Test
    void exponentialCapIsBounded() {
        assertEquals(1000, policy.exponentialCapMs(0));
        assertEquals(2000, policy.exponentialCapMs(1));
        assertEquals(4000, policy.exponentialCapMs(2));
        assertEquals(8000, policy.exponentialCapMs(3));
        assertEquals(8000, policy.exponentialCapMs(10));
    }

    @Test
    void fullJitterStaysWithinCeiling() {
        for (int attempt = 0; attempt < 8; attempt++) {
            long ceiling = policy.exponentialCapMs(attempt);
            for (int i = 0; i < 50; i++) {
                long delay = policy.fullJitterMs(attempt);
                assertTrue(delay >= 0 && delay <= ceiling, "delay " + delay + " ceiling " + ceiling);
            }
            assertEquals(0, policy.fullJitterMs(attempt, 0.0));
            assertEquals(ceiling, policy.fullJitterMs(attempt, 1.0));
        }
    }

    @Test
    void retryAfterIsHonoredAndCapped() {
        assertEquals(2500, policy.delayMs(4, 2500L));
        assertEquals(8000, policy.delayMs(4, 60_000L));
    }
}
