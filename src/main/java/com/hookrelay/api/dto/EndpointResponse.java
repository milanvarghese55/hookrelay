package com.hookrelay.api.dto;

import com.hookrelay.domain.CircuitState;
import com.hookrelay.domain.EndpointStatus;
import com.hookrelay.domain.WebhookEndpoint;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record EndpointResponse(
        UUID id,
        String name,
        String targetUrl,
        List<String> eventTypes,
        EndpointStatus status,
        int maxAttempts,
        int timeoutMs,
        CircuitState circuitState,
        int consecutiveFailures,
        Instant circuitOpenedAt,
        boolean secretRotationActive,
        Instant previousSecretExpiresAt,
        String secret,
        String previousSecret,
        Instant createdAt,
        Instant updatedAt
) {
    public static EndpointResponse from(WebhookEndpoint endpoint, boolean includeSecrets) {
        Instant now = Instant.now();
        boolean rotation = endpoint.previousSecretActive(now);
        return new EndpointResponse(
                endpoint.getId(),
                endpoint.getName(),
                endpoint.getTargetUrl(),
                List.copyOf(endpoint.getEventTypes()),
                endpoint.getStatus(),
                endpoint.getMaxAttempts(),
                endpoint.getTimeoutMs(),
                endpoint.getCircuitState(),
                endpoint.getConsecutiveFailures(),
                endpoint.getCircuitOpenedAt(),
                rotation,
                rotation ? endpoint.getPreviousSecretExpiresAt() : null,
                includeSecrets ? endpoint.getSecret() : mask(endpoint.getSecret()),
                includeSecrets && rotation ? endpoint.getPreviousSecret() : null,
                endpoint.getCreatedAt(),
                endpoint.getUpdatedAt()
        );
    }

    private static String mask(String secret) {
        if (secret == null || secret.length() < 8) {
            return "********";
        }
        return secret.substring(0, 6) + "…" + secret.substring(secret.length() - 4);
    }
}
