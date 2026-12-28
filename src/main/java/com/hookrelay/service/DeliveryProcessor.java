package com.hookrelay.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hookrelay.delivery.DeliveryResult;
import com.hookrelay.delivery.WebhookHttpClient;
import com.hookrelay.domain.CircuitState;
import com.hookrelay.domain.DeliveryJob;
import com.hookrelay.domain.JobStatus;
import com.hookrelay.domain.WebhookEndpoint;
import com.hookrelay.domain.WebhookEvent;
import com.hookrelay.repo.DeliveryJobRepository;
import com.hookrelay.repo.WebhookEndpointRepository;
import com.hookrelay.repo.WebhookEventRepository;
import com.hookrelay.worker.ClaimedJob;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class DeliveryProcessor {

    private static final Logger log = LoggerFactory.getLogger(DeliveryProcessor.class);

    private final DeliveryJobRepository jobs;
    private final WebhookEndpointRepository endpoints;
    private final WebhookEventRepository events;
    private final WebhookHttpClient httpClient;
    private final DeliveryCompletionService completionService;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;

    public DeliveryProcessor(
            DeliveryJobRepository jobs,
            WebhookEndpointRepository endpoints,
            WebhookEventRepository events,
            WebhookHttpClient httpClient,
            DeliveryCompletionService completionService,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry
    ) {
        this.jobs = jobs;
        this.endpoints = endpoints;
        this.events = events;
        this.httpClient = httpClient;
        this.completionService = completionService;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
    }

    public void process(ClaimedJob claimed) {
        DeliveryJob job = jobs.findById(claimed.id()).orElse(null);
        WebhookEndpoint endpoint = endpoints.findById(claimed.endpointId()).orElse(null);
        WebhookEvent event = events.findById(claimed.eventId()).orElse(null);
        if (job == null || endpoint == null || event == null) {
            log.warn("Skipping claimed job {} because related rows are missing", claimed.id());
            return;
        }
        if (job.getStatus() != JobStatus.IN_FLIGHT) {
            return;
        }

        String body = envelope(event, job);
        Timer.Sample sample = Timer.start(meterRegistry);
        DeliveryResult result = httpClient.post(endpoint, job.getId(), body);
        sample.stop(Timer.builder("hookrelay.delivery.latency").register(meterRegistry));
        completionService.complete(job.getId(), endpoint.getId(), result);
    }

    private String envelope(WebhookEvent event, DeliveryJob job) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("id", event.getId().toString());
        node.put("type", event.getEventType());
        node.put("deliveryId", job.getId().toString());
        node.set("data", event.getPayload());
        node.put("createdAt", event.getCreatedAt().toString());
        try {
            return objectMapper.writeValueAsString(node);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to serialize webhook payload", e);
        }
    }

    public boolean endpointAllowsDelivery(WebhookEndpoint endpoint) {
        return endpoint.getCircuitState() != CircuitState.OPEN;
    }
}
