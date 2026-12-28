package com.hookrelay.worker;

import java.time.Instant;
import java.util.UUID;

public record ClaimedJob(
        UUID id,
        UUID eventId,
        UUID endpointId,
        int attemptCount,
        int maxAttempts,
        Instant lockedUntil,
        String lockedBy
) {}
