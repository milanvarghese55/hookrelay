package com.hookrelay.worker;

import com.hookrelay.config.HookRelayProperties;
import com.hookrelay.service.CircuitBreakerService;
import com.hookrelay.service.DeliveryProcessor;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
@ConditionalOnProperty(prefix = "hookrelay.worker", name = "enabled", havingValue = "true", matchIfMissing = true)
public class WorkerRuntime {

    private static final Logger log = LoggerFactory.getLogger(WorkerRuntime.class);

    private final JobClaimRepository claims;
    private final DeliveryProcessor processor;
    private final CircuitBreakerService circuitBreaker;
    private final HookRelayProperties properties;
    private final MeterRegistry meterRegistry;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private ExecutorService workers;
    private ExecutorService housekeeping;

    public WorkerRuntime(
            JobClaimRepository claims,
            DeliveryProcessor processor,
            CircuitBreakerService circuitBreaker,
            HookRelayProperties properties,
            MeterRegistry meterRegistry
    ) {
        this.claims = claims;
        this.processor = processor;
        this.circuitBreaker = circuitBreaker;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
        start();
    }

    private void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        int poolSize = Math.max(1, properties.worker().poolSize());
        workers = Executors.newFixedThreadPool(poolSize, r -> {
            Thread t = new Thread(r);
            t.setName("hookrelay-worker-" + t.threadId());
            t.setDaemon(true);
            return t;
        });
        housekeeping = Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r);
            t.setName("hookrelay-housekeeping-" + t.threadId());
            t.setDaemon(true);
            return t;
        });
        for (int i = 0; i < poolSize; i++) {
            String workerId = workerId(i);
            workers.submit(() -> loop(workerId));
        }
        housekeeping.submit(this::reaperLoop);
        housekeeping.submit(this::circuitLoop);
        log.info("Started HookRelay worker pool size={}", poolSize);
    }

    private void loop(String workerId) {
        while (running.get()) {
            try {
                List<ClaimedJob> batch = claims.claimDueJobs(
                        workerId,
                        properties.worker().batchSize(),
                        properties.lease().durationMs()
                );
                if (batch.isEmpty()) {
                    sleep(properties.worker().pollIntervalMs());
                    continue;
                }
                meterRegistry.counter("hookrelay.jobs.claimed").increment(batch.size());
                for (ClaimedJob job : batch) {
                    if (!running.get()) {
                        break;
                    }
                    try {
                        processor.process(job);
                    } catch (Exception ex) {
                        log.warn("Worker {} failed to process job {}: {}", workerId, job.id(), ex.toString(), ex);
                    }
                }
            } catch (Exception ex) {
                log.warn("Worker {} loop error: {}", workerId, ex.toString());
                sleep(properties.worker().pollIntervalMs());
            }
        }
    }

    private void reaperLoop() {
        while (running.get()) {
            try {
                int reaped = claims.reapExpiredLeases();
                if (reaped > 0) {
                    meterRegistry.counter("hookrelay.leases.reaped").increment(reaped);
                    log.info("Reaped {} expired delivery leases", reaped);
                }
            } catch (Exception ex) {
                log.warn("Lease reaper error: {}", ex.toString());
            }
            sleep(properties.lease().reaperIntervalMs());
        }
    }

    private void circuitLoop() {
        while (running.get()) {
            try {
                circuitBreaker.promoteOpenCircuits();
            } catch (Exception ex) {
                log.warn("Circuit breaker tick error: {}", ex.toString());
            }
            sleep(properties.circuit().tickIntervalMs());
        }
    }

    @PreDestroy
    public void stop() {
        running.set(false);
        shutdown(workers);
        shutdown(housekeeping);
    }

    private static void shutdown(ExecutorService executor) {
        if (executor == null) {
            return;
        }
        executor.shutdownNow();
        try {
            executor.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(Math.max(10, ms));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String workerId(int index) {
        String host = "local";
        try {
            host = InetAddress.getLocalHost().getHostName();
        } catch (Exception ignored) {
        }
        return host + "-" + index + "-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
