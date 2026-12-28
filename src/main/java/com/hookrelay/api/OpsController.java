package com.hookrelay.api;

import com.hookrelay.api.dto.EndpointRequest;
import com.hookrelay.api.dto.EventRequest;
import com.hookrelay.api.dto.EventResponse;
import com.hookrelay.api.dto.OpsMetricsResponse;
import com.hookrelay.service.EndpointService;
import com.hookrelay.service.EventIngestionService;
import com.hookrelay.service.OpsService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/ops")
@Tag(name = "Ops")
public class OpsController {

    private final OpsService ops;
    private final EventIngestionService ingestion;
    private final EndpointService endpoints;
    private final ObjectMapper objectMapper;

    public OpsController(
            OpsService ops,
            EventIngestionService ingestion,
            EndpointService endpoints,
            ObjectMapper objectMapper
    ) {
        this.ops = ops;
        this.ingestion = ingestion;
        this.endpoints = endpoints;
        this.objectMapper = objectMapper;
    }

    @GetMapping("/metrics")
    @Operation(summary = "Live queue metrics")
    public OpsMetricsResponse metrics() {
        return ops.metrics();
    }

    @PostMapping("/test-event")
    @Operation(summary = "Send a demo event, creating a local demo endpoint if needed")
    public EventResponse sendTestEvent() {
        ensureDemoEndpoint();
        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("source", "dashboard");
        payload.put("message", "HookRelay test event");
        payload.put("nonce", UUID.randomUUID().toString());
        return ingestion.ingest(new EventRequest("demo.test", payload), null);
    }

    private void ensureDemoEndpoint() {
        boolean exists = endpoints.list().stream()
                .anyMatch(e -> e.targetUrl().contains("/demo/receiver"));
        if (!exists) {
            endpoints.create(new EndpointRequest(
                    "Demo receiver",
                    "http://127.0.0.1:8080/demo/receiver",
                    List.of("*"),
                    null,
                    5,
                    3000
            ));
        }
    }
}
