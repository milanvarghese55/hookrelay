package com.hookrelay.delivery;

import com.hookrelay.config.HookRelayProperties;
import com.hookrelay.crypto.HmacSigner;
import com.hookrelay.domain.WebhookEndpoint;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.UUID;

@Component
public class WebhookHttpClient {

    private final HttpClient httpClient;
    private final HookRelayProperties properties;

    public WebhookHttpClient(HookRelayProperties properties) {
        this.properties = properties;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.http().connectTimeoutMs()))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    public DeliveryResult post(WebhookEndpoint endpoint, UUID jobId, String body) {
        long started = System.nanoTime();
        long timestamp = Instant.now().getEpochSecond();
        String currentSig = HmacSigner.sign(endpoint.getSecret(), timestamp, body);
        String previousSig = null;
        if (endpoint.previousSecretActive(Instant.now())) {
            previousSig = HmacSigner.sign(endpoint.getPreviousSecret(), timestamp, body);
        }
        String signatureHeader = HmacSigner.header(timestamp, currentSig, previousSig);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(endpoint.getTargetUrl()))
                .timeout(Duration.ofMillis(endpoint.getTimeoutMs()))
                .header("Content-Type", "application/json")
                .header("User-Agent", "HookRelay/1.0")
                .header("X-HookRelay-Id", jobId.toString())
                .header("X-HookRelay-Timestamp", Long.toString(timestamp))
                .header("X-HookRelay-Signature", signatureHeader)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int latency = elapsedMs(started);
            Long retryAfter = parseRetryAfter(response.headers().firstValue("Retry-After").orElse(null));
            return new DeliveryResult(
                    response.statusCode(),
                    latency,
                    excerpt(response.body()),
                    null,
                    retryAfter,
                    false
            );
        } catch (HttpTimeoutException ex) {
            return new DeliveryResult(null, elapsedMs(started), null, "timeout: " + ex.getMessage(), null, true);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new DeliveryResult(null, elapsedMs(started), null, "interrupted", null, true);
        } catch (Exception ex) {
            return new DeliveryResult(null, elapsedMs(started), null, excerpt(ex.getClass().getSimpleName() + ": " + ex.getMessage()), null, true);
        }
    }

    public boolean verifyIncoming(WebhookEndpoint endpoint, String signatureHeader, String body) {
        long now = Instant.now().getEpochSecond();
        long tolerance = properties.signature().toleranceSeconds();
        if (HmacSigner.verify(endpoint.getSecret(), signatureHeader, body, now, tolerance)) {
            return true;
        }
        return endpoint.previousSecretActive(Instant.now())
                && HmacSigner.verify(endpoint.getPreviousSecret(), signatureHeader, body, now, tolerance);
    }

    static Long parseRetryAfter(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            long seconds = Long.parseLong(raw.trim());
            return Math.max(0, seconds) * 1000L;
        } catch (NumberFormatException ignored) {
            try {
                Instant when = ZonedDateTime.parse(raw.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
                return Math.max(0, Duration.between(Instant.now(), when).toMillis());
            } catch (DateTimeParseException ex) {
                return null;
            }
        }
    }

    private static int elapsedMs(long startedNanos) {
        return (int) Math.min(Integer.MAX_VALUE, (System.nanoTime() - startedNanos) / 1_000_000L);
    }

    static String excerpt(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.replaceAll("\\s+", " ").trim();
        return trimmed.length() <= 500 ? trimmed : trimmed.substring(0, 500);
    }
}
