package com.hookrelay.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hookrelay.api.dto.EventRequest;
import com.hookrelay.api.dto.EventResponse;
import com.hookrelay.domain.DeliveryJob;
import com.hookrelay.domain.WebhookEvent;
import com.hookrelay.repo.DeliveryJobRepository;
import com.hookrelay.repo.WebhookEventRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class EventIngestionService {

    private final WebhookEventRepository events;
    private final DeliveryJobRepository jobs;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate tx;

    public EventIngestionService(
            WebhookEventRepository events,
            DeliveryJobRepository jobs,
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.events = events;
        this.jobs = jobs;
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public EventResponse ingest(EventRequest request, String idempotencyKey) {
        String key = normalizeKey(idempotencyKey);
        if (key != null) {
            var existing = events.findByIdempotencyKey(key);
            if (existing.isPresent()) {
                return duplicate(existing.get());
            }
        }
        try {
            return tx.execute(status -> insertAndFanOut(request, key));
        } catch (DataIntegrityViolationException ex) {
            if (key == null) {
                throw ex;
            }
            WebhookEvent winner = events.findByIdempotencyKey(key)
                    .orElseThrow(() -> ex);
            return duplicate(winner);
        }
    }

    public EventResponse get(UUID id) {
        WebhookEvent event = events.findById(id)
                .orElseThrow(() -> new com.hookrelay.api.ApiException(
                        org.springframework.http.HttpStatus.NOT_FOUND, "event not found"));
        List<UUID> jobIds = jobs.findByEventId(event.getId()).stream().map(DeliveryJob::getId).toList();
        return EventResponse.from(event, false, jobIds);
    }

    private EventResponse insertAndFanOut(EventRequest request, String key) {
        Instant now = Instant.now();
        UUID eventId = UUID.randomUUID();
        String payloadJson;
        try {
            payloadJson = objectMapper.writeValueAsString(request.payload());
        } catch (Exception e) {
            throw new IllegalArgumentException("payload must be valid JSON", e);
        }

        jdbc.update("""
                        INSERT INTO events (id, idempotency_key, event_type, payload, created_at)
                        VALUES (?, ?, ?, ?::jsonb, ?)
                        """,
                eventId, key, request.eventType().trim(), payloadJson, Timestamp.from(now));

        List<EndpointMatch> matches = jdbc.query("""
                        SELECT id, max_attempts
                        FROM webhook_endpoints
                        WHERE status = 'ACTIVE'
                          AND ('*' = ANY(event_types) OR ? = ANY(event_types))
                        """,
                (rs, rowNum) -> new EndpointMatch(
                        rs.getObject("id", UUID.class),
                        rs.getInt("max_attempts")
                ),
                request.eventType().trim());

        List<UUID> jobIds = new ArrayList<>();
        for (EndpointMatch match : matches) {
            UUID jobId = UUID.randomUUID();
            jdbc.update("""
                            INSERT INTO delivery_jobs (
                                id, event_id, endpoint_id, status, attempt_count, max_attempts,
                                next_attempt_at, created_at, updated_at
                            ) VALUES (?, ?, ?, 'PENDING', 0, ?, ?, ?, ?)
                            """,
                    jobId, eventId, match.id(), match.maxAttempts(),
                    Timestamp.from(now), Timestamp.from(now), Timestamp.from(now));
            jobIds.add(jobId);
        }

        WebhookEvent event = events.findById(eventId).orElseThrow();
        return EventResponse.from(event, false, jobIds);
    }

    private EventResponse duplicate(WebhookEvent event) {
        List<UUID> jobIds = jobs.findByEventId(event.getId()).stream().map(DeliveryJob::getId).toList();
        return EventResponse.from(event, true, jobIds);
    }

    private static String normalizeKey(String idempotencyKey) {
        if (idempotencyKey == null) {
            return null;
        }
        String trimmed = idempotencyKey.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record EndpointMatch(UUID id, int maxAttempts) {}
}
