package com.hookrelay;

import com.hookrelay.crypto.HmacSigner;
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
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class DeliveryHappyPathIT extends AbstractIntegrationTest {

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
    void deliversSignedPayloadAndRecordsAttempt() {
        HttpEntity<String> create = new HttpEntity<>("""
                {"name":"happy","targetUrl":"%s","eventTypes":["*"],"maxAttempts":3,"timeoutMs":2000}
                """.formatted(receiverUrl()), jsonHeaders());
        ResponseEntity<Map> created = rest.exchange(url("/api/v1/endpoints"), HttpMethod.POST, create, Map.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String secret = created.getBody().get("secret").toString();

        ResponseEntity<Map> ingested = rest.exchange(
                url("/api/v1/events"),
                HttpMethod.POST,
                new HttpEntity<>("{\"eventType\":\"order.created\",\"payload\":{\"sku\":\"abc\"}}", jsonHeaders()),
                Map.class
        );
        String jobId = ((List<?>) ingested.getBody().get("deliveryJobIds")).getFirst().toString();

        await().atMost(Duration.ofSeconds(8)).untilAsserted(() -> {
            String status = jdbc.queryForObject("SELECT status FROM delivery_jobs WHERE id = ?::uuid", String.class, jobId);
            assertThat(status).isEqualTo("SUCCEEDED");
        });

        await().atMost(Duration.ofSeconds(2)).untilAsserted(() -> assertThat(demoReceiver.receivedCount()).isGreaterThan(0));
        Map receiver = rest.getForObject(url("/demo/receiver"), Map.class);
        List<Map<String, Object>> received = (List<Map<String, Object>>) receiver.get("received");
        Map<String, Object> last = received.getFirst();
        String signature = String.valueOf(last.get("signature"));
        String body = String.valueOf(last.get("body"));
        assertThat(signature).contains("t=").contains("v1=");
        assertThat(HmacSigner.verify(secret, signature, body, Instant.now().getEpochSecond(), 300)).isTrue();

        Integer attempts = jdbc.queryForObject(
                "SELECT COUNT(*) FROM delivery_attempts WHERE job_id = ?::uuid", Integer.class, jobId);
        assertThat(attempts).isEqualTo(1);
    }

    private static HttpHeaders jsonHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }
}
