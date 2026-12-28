package com.hookrelay.circuit;

import com.hookrelay.domain.CircuitState;

import java.time.Duration;
import java.time.Instant;

/**
 * Pure circuit-breaker transitions used by persistence and unit tests.
 */
public final class CircuitBreakerPolicy {

    private CircuitBreakerPolicy() {}

    public record Snapshot(CircuitState state, int consecutiveFailures, Instant openedAt) {}

    public static Snapshot onSuccess(Snapshot current) {
        return new Snapshot(CircuitState.CLOSED, 0, null);
    }

    public static Snapshot onFailure(Snapshot current, int threshold, Instant now) {
        if (current.state() == CircuitState.HALF_OPEN) {
            return new Snapshot(CircuitState.OPEN, current.consecutiveFailures() + 1, now);
        }
        int failures = current.consecutiveFailures() + 1;
        if (failures >= threshold) {
            return new Snapshot(CircuitState.OPEN, failures, now);
        }
        return new Snapshot(CircuitState.CLOSED, failures, current.openedAt());
    }

    public static Snapshot maybeHalfOpen(Snapshot current, Instant now, Duration cooldown) {
        if (current.state() != CircuitState.OPEN || current.openedAt() == null) {
            return current;
        }
        if (!now.isBefore(current.openedAt().plus(cooldown))) {
            return new Snapshot(CircuitState.HALF_OPEN, current.consecutiveFailures(), current.openedAt());
        }
        return current;
    }

    public static boolean allowsTraffic(CircuitState state) {
        return state == CircuitState.CLOSED || state == CircuitState.HALF_OPEN;
    }
}
