package com.hookrelay.api.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.hookrelay.domain.WebhookEvent;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record EventResponse(
        UUID id,
        String eventType,
        JsonNode payload,
        String idempotencyKey,
        boolean duplicate,
        List<UUID> deliveryJobIds,
        Instant createdAt
) {
    public static EventResponse from(WebhookEvent event, boolean duplicate, List<UUID> jobIds) {
        return new EventResponse(
                event.getId(),
                event.getEventType(),
                event.getPayload(),
                event.getIdempotencyKey(),
                duplicate,
                jobIds,
                event.getCreatedAt()
        );
    }
}
