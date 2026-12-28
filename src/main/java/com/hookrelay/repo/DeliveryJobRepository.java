package com.hookrelay.repo;

import com.hookrelay.domain.DeliveryJob;
import com.hookrelay.domain.JobStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface DeliveryJobRepository extends JpaRepository<DeliveryJob, UUID> {
    List<DeliveryJob> findByEventId(UUID eventId);

    List<DeliveryJob> findTop50ByOrderByCreatedAtDesc();

    List<DeliveryJob> findByEndpointIdAndStatus(UUID endpointId, JobStatus status);

    long countByStatus(JobStatus status);
}
