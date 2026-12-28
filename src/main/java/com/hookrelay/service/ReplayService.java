package com.hookrelay.service;

import com.hookrelay.api.ApiException;
import com.hookrelay.api.dto.DeliveryResponse;
import com.hookrelay.domain.DeliveryJob;
import com.hookrelay.domain.JobStatus;
import com.hookrelay.repo.DeliveryJobRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class ReplayService {

    private final DeliveryJobRepository jobs;
    private final EndpointService endpoints;

    public ReplayService(DeliveryJobRepository jobs, EndpointService endpoints) {
        this.jobs = jobs;
        this.endpoints = endpoints;
    }

    @Transactional
    public DeliveryResponse replay(UUID jobId) {
        DeliveryJob job = jobs.findById(jobId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "delivery not found"));
        if (job.getStatus() != JobStatus.DEAD_LETTER) {
            throw new ApiException(HttpStatus.CONFLICT, "only DEAD_LETTER deliveries can be replayed");
        }
        reset(job);
        return DeliveryResponse.from(job);
    }

    @Transactional
    public List<DeliveryResponse> replayEndpointDlq(UUID endpointId) {
        endpoints.require(endpointId);
        List<DeliveryJob> dead = jobs.findByEndpointIdAndStatus(endpointId, JobStatus.DEAD_LETTER);
        dead.forEach(this::reset);
        return dead.stream().map(DeliveryResponse::from).toList();
    }

    private void reset(DeliveryJob job) {
        Instant now = Instant.now();
        job.setStatus(JobStatus.PENDING);
        job.setAttemptCount(0);
        job.setNextAttemptAt(now);
        job.setLockedUntil(null);
        job.setLockedBy(null);
        job.setCompletedAt(null);
        job.setLastError(null);
        job.setLastHttpStatus(null);
        job.setUpdatedAt(now);
    }
}
