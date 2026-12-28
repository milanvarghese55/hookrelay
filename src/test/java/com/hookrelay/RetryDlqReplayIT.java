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
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class RetryDlqReplayIT extends AbstractIntegrationTest {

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
    void retriesThenDeadLettersThenReplaySucceeds() {
        setMode("FAIL");
        String endpointId = createEndpoint(3);

        ResponseEntity<Map> ingested = rest.exchange(
                url("/api/v1/events"),
                HttpMethod.POST,
                new HttpEntity<>("{\"eventType\":\"demo.test\",\"payload\":{\"n\":1}}", jsonHeaders()),
                Map.class
        );
        assertThat(ingested.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String jobId = ((List<?>) ingested.getBody().get("deliveryJobIds")).getFirst().toString();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            String status = jdbc.queryForObject("SELECT status FROM delivery_jobs WHERE id = ?::uuid", String.class, jobId);
            assertThat(status).isEqualTo("DEAD_LETTER");
        });

        Integer attempts = jdbc.queryForObject(
                "SELECT COUNT(*) FROM delivery_attempts WHERE job_id = ?::uuid", Integer.class, jobId);
        assertThat(attempts).isGreaterThanOrEqualTo(3);

        setMode("SUCCESS");
        ResponseEntity<Map> replayed = rest.exchange(
                url("/api/v1/deliveries/" + jobId + "/replay"),
                HttpMethod.POST,
                HttpEntity.EMPTY,
                Map.class
        );
        assertThat(replayed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(replayed.getBody().get("status")).isEqualTo("PENDING");

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            String status = jdbc.queryForObject("SELECT status FROM delivery_jobs WHERE id = ?::uuid", String.class, jobId);
            assertThat(status).isEqualTo("SUCCEEDED");
        });

        ResponseEntity<List> bulk = rest.exchange(
                url("/api/v1/endpoints/" + endpointId + "/dlq/replay"),
                HttpMethod.POST,
                HttpEntity.EMPTY,
                List.class
        );
        assertThat(bulk.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void nonRetryableClientErrorGoesStraightToDeadLetter() {
        HttpEntity<String> endpoint = new HttpEntity<>("""
                {"name":"gone","targetUrl":"%s","eventTypes":["demo.test"],"maxAttempts":5,"timeoutMs":2000}
                """.formatted(url("/does-not-exist")), jsonHeaders());
        rest.exchange(url("/api/v1/endpoints"), HttpMethod.POST, endpoint, Map.class);

        ResponseEntity<Map> ingested = rest.exchange(
                url("/api/v1/events"),
                HttpMethod.POST,
                new HttpEntity<>("{\"eventType\":\"demo.test\",\"payload\":{}}", jsonHeaders()),
                Map.class
        );
        String jobId = ((List<?>) ingested.getBody().get("deliveryJobIds")).getFirst().toString();

        await().atMost(Duration.ofSeconds(8)).untilAsserted(() -> {
            String status = jdbc.queryForObject("SELECT status FROM delivery_jobs WHERE id = ?::uuid", String.class, jobId);
            assertThat(status).isEqualTo("DEAD_LETTER");
        });
        Integer attempts = jdbc.queryForObject(
                "SELECT attempt_count FROM delivery_jobs WHERE id = ?::uuid", Integer.class, jobId);
        assertThat(attempts).isEqualTo(1);
    }

    private String createEndpoint(int maxAttempts) {
        HttpEntity<String> request = new HttpEntity<>("""
                {"name":"retry","targetUrl":"%s","eventTypes":["demo.test"],"maxAttempts":%d,"timeoutMs":2000}
                """.formatted(receiverUrl(), maxAttempts), jsonHeaders());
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
