package com.hookrelay.api.dto;

import com.hookrelay.domain.DeliveryAttempt;

import java.time.Instant;
import java.util.UUID;

public record AttemptResponse(
        UUID id,
        UUID jobId,
        int attemptNumber,
        Integer httpStatus,
        int latencyMs,
        String responseExcerpt,
        String errorExcerpt,
        Instant attemptedAt
) {
    public static AttemptResponse from(DeliveryAttempt attempt) {
        return new AttemptResponse(
                attempt.getId(),
                attempt.getJobId(),
                attempt.getAttemptNumber(),
                attempt.getHttpStatus(),
                attempt.getLatencyMs(),
                attempt.getResponseExcerpt(),
                attempt.getErrorExcerpt(),
                attempt.getAttemptedAt()
        );
    }
}
