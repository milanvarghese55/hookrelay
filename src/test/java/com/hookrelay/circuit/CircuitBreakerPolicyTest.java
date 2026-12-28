package com.hookrelay.circuit;

import com.hookrelay.domain.CircuitState;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CircuitBreakerPolicyTest {

    @Test
    void tripsOpenAfterThresholdAndRecoversThroughHalfOpen() {
        Instant t0 = Instant.parse("2026-01-01T00:00:00Z");
        CircuitBreakerPolicy.Snapshot snap = new CircuitBreakerPolicy.Snapshot(CircuitState.CLOSED, 0, null);

        snap = CircuitBreakerPolicy.onFailure(snap, 3, t0);
        snap = CircuitBreakerPolicy.onFailure(snap, 3, t0);
        assertEquals(CircuitState.CLOSED, snap.state());
        assertEquals(2, snap.consecutiveFailures());

        snap = CircuitBreakerPolicy.onFailure(snap, 3, t0);
        assertEquals(CircuitState.OPEN, snap.state());
        assertFalse(CircuitBreakerPolicy.allowsTraffic(snap.state()));

        snap = CircuitBreakerPolicy.maybeHalfOpen(snap, t0.plusSeconds(10), Duration.ofSeconds(30));
        assertEquals(CircuitState.OPEN, snap.state());

        snap = CircuitBreakerPolicy.maybeHalfOpen(snap, t0.plusSeconds(30), Duration.ofSeconds(30));
        assertEquals(CircuitState.HALF_OPEN, snap.state());
        assertTrue(CircuitBreakerPolicy.allowsTraffic(snap.state()));

        CircuitBreakerPolicy.Snapshot failedProbe = CircuitBreakerPolicy.onFailure(snap, 3, t0.plusSeconds(31));
        assertEquals(CircuitState.OPEN, failedProbe.state());

        CircuitBreakerPolicy.Snapshot recovered = CircuitBreakerPolicy.onSuccess(snap);
        assertEquals(CircuitState.CLOSED, recovered.state());
        assertEquals(0, recovered.consecutiveFailures());
    }
}
