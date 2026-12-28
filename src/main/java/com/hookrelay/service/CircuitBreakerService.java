package com.hookrelay.service;

import com.hookrelay.circuit.CircuitBreakerPolicy;
import com.hookrelay.config.HookRelayProperties;
import com.hookrelay.domain.CircuitState;
import com.hookrelay.domain.WebhookEndpoint;
import com.hookrelay.repo.WebhookEndpointRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Service
public class CircuitBreakerService {

    private final WebhookEndpointRepository endpoints;
    private final HookRelayProperties properties;

    public CircuitBreakerService(WebhookEndpointRepository endpoints, HookRelayProperties properties) {
        this.endpoints = endpoints;
        this.properties = properties;
    }

    @Transactional
    public void recordSuccess(UUID endpointId) {
        endpoints.findById(endpointId).ifPresent(endpoint -> {
            CircuitBreakerPolicy.Snapshot next = CircuitBreakerPolicy.onSuccess(snapshot(endpoint));
            apply(endpoint, next);
        });
    }

    @Transactional
    public void recordFailure(UUID endpointId) {
        endpoints.findById(endpointId).ifPresent(endpoint -> {
            CircuitBreakerPolicy.Snapshot next = CircuitBreakerPolicy.onFailure(
                    snapshot(endpoint),
                    properties.circuit().failureThreshold(),
                    Instant.now()
            );
            apply(endpoint, next);
        });
    }

    @Transactional
    public int promoteOpenCircuits() {
        Instant now = Instant.now();
        Duration cooldown = Duration.ofMillis(properties.circuit().cooldownMs());
        int promoted = 0;
        for (WebhookEndpoint endpoint : endpoints.findAll()) {
            CircuitBreakerPolicy.Snapshot next = CircuitBreakerPolicy.maybeHalfOpen(snapshot(endpoint), now, cooldown);
            if (next.state() == CircuitState.HALF_OPEN && endpoint.getCircuitState() == CircuitState.OPEN) {
                apply(endpoint, next);
                promoted++;
            }
        }
        return promoted;
    }

    private static CircuitBreakerPolicy.Snapshot snapshot(WebhookEndpoint endpoint) {
        return new CircuitBreakerPolicy.Snapshot(
                endpoint.getCircuitState(),
                endpoint.getConsecutiveFailures(),
                endpoint.getCircuitOpenedAt()
        );
    }

    private static void apply(WebhookEndpoint endpoint, CircuitBreakerPolicy.Snapshot snapshot) {
        endpoint.setCircuitState(snapshot.state());
        endpoint.setConsecutiveFailures(snapshot.consecutiveFailures());
        endpoint.setCircuitOpenedAt(snapshot.openedAt());
        endpoint.setUpdatedAt(Instant.now());
    }
}
