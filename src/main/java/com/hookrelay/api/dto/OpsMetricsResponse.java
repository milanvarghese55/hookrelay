package com.hookrelay.api.dto;

public record OpsMetricsResponse(
        long pending,
        long inFlight,
        long succeeded,
        long deadLetter,
        long endpoints,
        long events
) {}
