package com.hookrelay.service;

import com.hookrelay.api.ApiException;
import com.hookrelay.api.dto.EndpointPatchRequest;
import com.hookrelay.api.dto.EndpointRequest;
import com.hookrelay.api.dto.EndpointResponse;
import com.hookrelay.config.HookRelayProperties;
import com.hookrelay.domain.CircuitState;
import com.hookrelay.domain.EndpointStatus;
import com.hookrelay.domain.WebhookEndpoint;
import com.hookrelay.repo.WebhookEndpointRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Service
public class EndpointService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final WebhookEndpointRepository endpoints;
    private final HookRelayProperties properties;

    public EndpointService(WebhookEndpointRepository endpoints, HookRelayProperties properties) {
        this.endpoints = endpoints;
        this.properties = properties;
    }

    @Transactional
    public EndpointResponse create(EndpointRequest request) {
        Instant now = Instant.now();
        WebhookEndpoint endpoint = new WebhookEndpoint();
        endpoint.setId(UUID.randomUUID());
        endpoint.setName(request.name().trim());
        endpoint.setTargetUrl(validateUrl(request.targetUrl()));
        endpoint.setEventTypes(normalizeTypes(request.eventTypes()));
        endpoint.setStatus(request.status() == null ? EndpointStatus.ACTIVE : request.status());
        endpoint.setMaxAttempts(request.maxAttempts() == null ? 8 : request.maxAttempts());
        endpoint.setTimeoutMs(request.timeoutMs() == null ? 5000 : request.timeoutMs());
        endpoint.setSecret(newSecret());
        endpoint.setCircuitState(CircuitState.CLOSED);
        endpoint.setConsecutiveFailures(0);
        endpoint.setCreatedAt(now);
        endpoint.setUpdatedAt(now);
        endpoints.save(endpoint);
        return EndpointResponse.from(endpoint, true);
    }

    @Transactional(readOnly = true)
    public List<EndpointResponse> list() {
        return endpoints.findAll().stream()
                .map(e -> EndpointResponse.from(e, false))
                .toList();
    }

    @Transactional(readOnly = true)
    public EndpointResponse get(UUID id) {
        return EndpointResponse.from(require(id), false);
    }

    @Transactional
    public EndpointResponse patch(UUID id, EndpointPatchRequest request) {
        WebhookEndpoint endpoint = require(id);
        if (request.name() != null) {
            endpoint.setName(request.name().trim());
        }
        if (request.targetUrl() != null) {
            endpoint.setTargetUrl(validateUrl(request.targetUrl()));
        }
        if (request.eventTypes() != null) {
            if (request.eventTypes().isEmpty()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "eventTypes must not be empty");
            }
            endpoint.setEventTypes(normalizeTypes(request.eventTypes()));
        }
        if (request.status() != null) {
            endpoint.setStatus(request.status());
        }
        if (request.maxAttempts() != null) {
            endpoint.setMaxAttempts(request.maxAttempts());
        }
        if (request.timeoutMs() != null) {
            endpoint.setTimeoutMs(request.timeoutMs());
        }
        endpoint.setUpdatedAt(Instant.now());
        return EndpointResponse.from(endpoint, false);
    }

    @Transactional
    public void delete(UUID id) {
        WebhookEndpoint endpoint = require(id);
        endpoints.delete(endpoint);
    }

    @Transactional
    public EndpointResponse rotateSecret(UUID id) {
        WebhookEndpoint endpoint = require(id);
        Instant now = Instant.now();
        endpoint.setPreviousSecret(endpoint.getSecret());
        endpoint.setPreviousSecretExpiresAt(now.plusMillis(properties.secretRotation().gracePeriodMs()));
        endpoint.setSecret(newSecret());
        endpoint.setUpdatedAt(now);
        return EndpointResponse.from(endpoint, true);
    }

    public WebhookEndpoint require(UUID id) {
        return endpoints.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "endpoint not found"));
    }

    static String newSecret() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return "whsec_" + HexFormat.of().formatHex(bytes);
    }

    private static List<String> normalizeTypes(List<String> types) {
        return types.stream().map(String::trim).filter(s -> !s.isEmpty()).distinct().toList();
    }

    private static String validateUrl(String raw) {
        try {
            URI uri = URI.create(raw.trim());
            String scheme = uri.getScheme();
            if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "targetUrl must be an http or https URL");
            }
            if (uri.getHost() == null) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "targetUrl must include a host");
            }
            return uri.toString();
        } catch (IllegalArgumentException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "targetUrl is invalid");
        }
    }
}
