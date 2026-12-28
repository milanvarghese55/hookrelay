package com.hookrelay.service;

import com.hookrelay.config.HookRelayProperties;
import com.hookrelay.delivery.DeliveryResult;
import com.hookrelay.domain.DeliveryAttempt;
import com.hookrelay.domain.DeliveryJob;
import com.hookrelay.domain.JobStatus;
import com.hookrelay.repo.DeliveryAttemptRepository;
import com.hookrelay.repo.DeliveryJobRepository;
import com.hookrelay.retry.BackoffPolicy;
import com.hookrelay.retry.RetryClassifier;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class DeliveryCompletionService {

    private final DeliveryJobRepository jobs;
    private final DeliveryAttemptRepository attempts;
    private final CircuitBreakerService circuitBreaker;
    private final BackoffPolicy backoffPolicy;
    private final MeterRegistry meterRegistry;

    public DeliveryCompletionService(
            DeliveryJobRepository jobs,
            DeliveryAttemptRepository attempts,
            CircuitBreakerService circuitBreaker,
            HookRelayProperties properties,
            MeterRegistry meterRegistry
    ) {
        this.jobs = jobs;
        this.attempts = attempts;
        this.circuitBreaker = circuitBreaker;
        this.backoffPolicy = new BackoffPolicy(properties.backoff().baseMs(), properties.backoff().capMs());
        this.meterRegistry = meterRegistry;
    }

    @Transactional
    public void complete(UUID jobId, UUID endpointId, DeliveryResult result) {
        DeliveryJob job = jobs.findById(jobId).orElse(null);
        if (job == null || job.getStatus() != JobStatus.IN_FLIGHT) {
            return;
        }
        Instant now = Instant.now();
        int attemptNumber = job.getAttemptCount() + 1;
        job.setAttemptCount(attemptNumber);
        job.setLastHttpStatus(result.httpStatus());
        job.setLastError(result.errorExcerpt());
        job.setLockedUntil(null);
        job.setLockedBy(null);
        job.setUpdatedAt(now);

        DeliveryAttempt attempt = new DeliveryAttempt();
        attempt.setId(UUID.randomUUID());
        attempt.setJobId(job.getId());
        attempt.setAttemptNumber(attemptNumber);
        attempt.setHttpStatus(result.httpStatus());
        attempt.setLatencyMs(result.latencyMs());
        attempt.setResponseExcerpt(result.responseExcerpt());
        attempt.setErrorExcerpt(result.errorExcerpt());
        attempt.setAttemptedAt(now);
        attempts.save(attempt);

        if (result.success()) {
            job.setStatus(JobStatus.SUCCEEDED);
            job.setCompletedAt(now);
            job.setLastError(null);
            circuitBreaker.recordSuccess(endpointId);
            meterRegistry.counter("hookrelay.delivery.success").increment();
            return;
        }

        boolean retryable = result.transportError() || RetryClassifier.isRetryableStatus(result.httpStatus());
        boolean circuitFailure = RetryClassifier.countsTowardCircuit(result.httpStatus(), result.transportError());
        if (circuitFailure) {
            circuitBreaker.recordFailure(endpointId);
        }

        if (!retryable || attemptNumber >= job.getMaxAttempts()) {
            job.setStatus(JobStatus.DEAD_LETTER);
            job.setCompletedAt(now);
            if (job.getLastError() == null) {
                job.setLastError(retryable ? "max attempts exhausted" : "non-retryable HTTP " + result.httpStatus());
            }
            meterRegistry.counter("hookrelay.delivery.dead_letter").increment();
            return;
        }

        long delay = backoffPolicy.delayMs(attemptNumber - 1, result.retryAfterMs());
        job.setStatus(JobStatus.PENDING);
        job.setNextAttemptAt(now.plusMillis(delay));
        meterRegistry.counter("hookrelay.delivery.retry").increment();
    }
}
