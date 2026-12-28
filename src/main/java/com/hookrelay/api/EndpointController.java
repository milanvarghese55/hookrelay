package com.hookrelay.api;

import com.hookrelay.api.dto.DeliveryResponse;
import com.hookrelay.api.dto.EndpointPatchRequest;
import com.hookrelay.api.dto.EndpointRequest;
import com.hookrelay.api.dto.EndpointResponse;
import com.hookrelay.service.EndpointService;
import com.hookrelay.service.ReplayService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/endpoints")
@Tag(name = "Endpoints")
public class EndpointController {

    private final EndpointService endpoints;
    private final ReplayService replayService;

    public EndpointController(EndpointService endpoints, ReplayService replayService) {
        this.endpoints = endpoints;
        this.replayService = replayService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Register a webhook endpoint")
    public EndpointResponse create(@Valid @RequestBody EndpointRequest request) {
        return endpoints.create(request);
    }

    @GetMapping
    @Operation(summary = "List webhook endpoints")
    public List<EndpointResponse> list() {
        return endpoints.list();
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get a webhook endpoint")
    public EndpointResponse get(@PathVariable UUID id) {
        return endpoints.get(id);
    }

    @PatchMapping("/{id}")
    @Operation(summary = "Update a webhook endpoint")
    public EndpointResponse patch(@PathVariable UUID id, @Valid @RequestBody EndpointPatchRequest request) {
        return endpoints.patch(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a webhook endpoint")
    public void delete(@PathVariable UUID id) {
        endpoints.delete(id);
    }

    @PostMapping("/{id}/rotate-secret")
    @Operation(summary = "Rotate the signing secret with a dual-signing grace window")
    public EndpointResponse rotate(@PathVariable UUID id) {
        return endpoints.rotateSecret(id);
    }

    @PostMapping("/{id}/dlq/replay")
    @Operation(summary = "Replay every dead-lettered delivery for an endpoint")
    public List<DeliveryResponse> replayDlq(@PathVariable UUID id) {
        return replayService.replayEndpointDlq(id);
    }
}
