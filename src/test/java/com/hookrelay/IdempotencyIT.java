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

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class IdempotencyIT extends AbstractIntegrationTest {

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
    void retriedProducerRequestsDoNotEnqueueDuplicateJobs() {
        createEndpoint();
        String key = "idem-" + UUID.randomUUID();
        HttpHeaders headers = jsonHeaders();
        headers.add("Idempotency-Key", key);
        HttpEntity<String> request = new HttpEntity<>("""
                {"eventType":"invoice.paid","payload":{"amount":42}}
                """, headers);

        ResponseEntity<Map> first = rest.exchange(url("/api/v1/events"), HttpMethod.POST, request, Map.class);
        ResponseEntity<Map> second = rest.exchange(url("/api/v1/events"), HttpMethod.POST, request, Map.class);

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getBody()).isNotNull();
        assertThat(second.getBody().get("duplicate")).isEqualTo(true);
        assertThat(second.getBody().get("id")).isEqualTo(first.getBody().get("id"));

        Integer events = jdbc.queryForObject("SELECT COUNT(*) FROM events", Integer.class);
        Integer jobs = jdbc.queryForObject("SELECT COUNT(*) FROM delivery_jobs", Integer.class);
        assertThat(events).isEqualTo(1);
        assertThat(jobs).isEqualTo(1);
    }

    private void createEndpoint() {
        HttpEntity<String> request = new HttpEntity<>("""
                {"name":"it","targetUrl":"%s","eventTypes":["invoice.paid"],"maxAttempts":3,"timeoutMs":2000}
                """.formatted(receiverUrl()), jsonHeaders());
        ResponseEntity<Map> response = rest.exchange(url("/api/v1/endpoints"), HttpMethod.POST, request, Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    private static HttpHeaders jsonHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }
}
