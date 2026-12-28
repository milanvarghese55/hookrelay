package com.hookrelay;

import com.hookrelay.demo.DemoReceiverController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class CircuitBreakerIT extends AbstractIntegrationTest {

    @Autowired
    TestRestTemplate rest;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DemoReceiverController demoReceiver;

    @BeforeEach
    void reset() {
        demoReceiver.reset();
        jdbc.update("DELETE FROM delivery_attempts");
        jdbc.update("DELETE FROM delivery_jobs");
        jdbc.update("DELETE FROM events");
        jdbc.update("DELETE FROM webhook_endpoints");
    }

    @Test
    void opensThenHalfOpensThenClosesOnRecovery() {
        setMode("FAIL");
        String endpointId = createEndpoint();

        for (int i = 0; i < 3; i++) {
            rest.exchange(
                    url("/api/v1/events"),
                    HttpMethod.POST,
                    new HttpEntity<>("{\"eventType\":\"demo.test\",\"payload\":{\"i\":" + i + "}}", jsonHeaders()),
                    Map.class
            );
        }

        await().atMost(Duration.ofSeconds(12)).untilAsserted(() -> {
            String state = jdbc.queryForObject(
                    "SELECT circuit_state FROM webhook_endpoints WHERE id = ?::uuid", String.class, endpointId);
            assertThat(state).isEqualTo("OPEN");
        });

        setMode("SUCCESS");

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            String state = jdbc.queryForObject(
                    "SELECT circuit_state FROM webhook_endpoints WHERE id = ?::uuid", String.class, endpointId);
            assertThat(state).isEqualTo("CLOSED");
        });
    }

    private String createEndpoint() {
        HttpEntity<String> request = new HttpEntity<>("""
                {"name":"breaker","targetUrl":"%s","eventTypes":["demo.test"],"maxAttempts":8,"timeoutMs":2000}
                """.formatted(receiverUrl()), jsonHeaders());
        ResponseEntity<Map> response = rest.exchange(url("/api/v1/endpoints"), HttpMethod.POST, request, Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return response.getBody().get("id").toString();
    }

    private void setMode(String mode) {
        rest.exchange(
                url("/demo/receiver/mode"),
                HttpMethod.PUT,
                new HttpEntity<>("{\"mode\":\"" + mode + "\"}", jsonHeaders()),
                Map.class
        );
    }

    private static HttpHeaders jsonHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }
}
