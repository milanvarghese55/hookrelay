package com.hookrelay.metrics;

import com.hookrelay.domain.JobStatus;
import com.hookrelay.repo.DeliveryJobRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.stereotype.Component;

@Component
public class QueueMetricsBinder implements MeterBinder {

    private final DeliveryJobRepository jobs;

    public QueueMetricsBinder(DeliveryJobRepository jobs) {
        this.jobs = jobs;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        for (JobStatus status : JobStatus.values()) {
            Gauge.builder("hookrelay.jobs", jobs, repo -> repo.countByStatus(status))
                    .tag("status", status.name())
                    .description("Delivery jobs by status")
                    .register(registry);
        }
    }
}
