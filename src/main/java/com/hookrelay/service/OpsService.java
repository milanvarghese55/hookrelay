package com.hookrelay.service;

import com.hookrelay.api.dto.AttemptResponse;
import com.hookrelay.api.dto.DeliveryResponse;
import com.hookrelay.api.dto.OpsMetricsResponse;
import com.hookrelay.domain.DeliveryJob;
import com.hookrelay.domain.JobStatus;
import com.hookrelay.repo.DeliveryAttemptRepository;
import com.hookrelay.repo.DeliveryJobRepository;
import com.hookrelay.repo.WebhookEndpointRepository;
import com.hookrelay.repo.WebhookEventRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class OpsService {

    private final DeliveryJobRepository jobs;
    private final DeliveryAttemptRepository attempts;
    private final WebhookEndpointRepository endpoints;
    private final WebhookEventRepository events;

    public OpsService(
            DeliveryJobRepository jobs,
            DeliveryAttemptRepository attempts,
            WebhookEndpointRepository endpoints,
            WebhookEventRepository events
    ) {
        this.jobs = jobs;
        this.attempts = attempts;
        this.endpoints = endpoints;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public OpsMetricsResponse metrics() {
        return new OpsMetricsResponse(
                jobs.countByStatus(JobStatus.PENDING),
                jobs.countByStatus(JobStatus.IN_FLIGHT),
                jobs.countByStatus(JobStatus.SUCCEEDED),
                jobs.countByStatus(JobStatus.DEAD_LETTER),
                endpoints.count(),
                events.count()
        );
    }

    @Transactional(readOnly = true)
    public List<DeliveryResponse> recentDeliveries() {
        return jobs.findTop50ByOrderByCreatedAtDesc().stream().map(DeliveryResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public DeliveryResponse get(UUID id) {
        DeliveryJob job = jobs.findById(id)
                .orElseThrow(() -> new com.hookrelay.api.ApiException(
                        org.springframework.http.HttpStatus.NOT_FOUND, "delivery not found"));
        return DeliveryResponse.from(job);
    }

    @Transactional(readOnly = true)
    public List<AttemptResponse> attempts(UUID jobId) {
        get(jobId);
        return attempts.findByJobIdOrderByAttemptNumberAsc(jobId).stream().map(AttemptResponse::from).toList();
    }
}
