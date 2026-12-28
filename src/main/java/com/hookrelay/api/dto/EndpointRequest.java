package com.hookrelay.api.dto;

import com.hookrelay.domain.EndpointStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

public record EndpointRequest(
        @NotBlank @Size(max = 200) String name,
        @NotBlank String targetUrl,
        @NotEmpty List<@NotBlank String> eventTypes,
        EndpointStatus status,
        @Min(1) @Max(32) Integer maxAttempts,
        @Min(100) @Max(60000) Integer timeoutMs
) {}
