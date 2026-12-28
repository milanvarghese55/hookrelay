package com.hookrelay.api.dto;

import com.hookrelay.domain.DeliveryJob;
import com.hookrelay.domain.JobStatus;

import java.time.Instant;
import java.util.UUID;

public record DeliveryResponse(
        UUID id,
        UUID eventId,
        UUID endpointId,
        JobStatus status,
        int attemptCount,
        int maxAttempts,
        Instant nextAttemptAt,
        Instant lockedUntil,
        String lockedBy,
        Integer lastHttpStatus,
        String lastError,
        Instant createdAt,
        Instant updatedAt,
        Instant completedAt
) {
    public static DeliveryResponse from(DeliveryJob job) {
        return new DeliveryResponse(
                job.getId(),
                job.getEventId(),
                job.getEndpointId(),
                job.getStatus(),
                job.getAttemptCount(),
                job.getMaxAttempts(),
                job.getNextAttemptAt(),
                job.getLockedUntil(),
                job.getLockedBy(),
                job.getLastHttpStatus(),
                job.getLastError(),
                job.getCreatedAt(),
                job.getUpdatedAt(),
                job.getCompletedAt()
        );
    }
}
