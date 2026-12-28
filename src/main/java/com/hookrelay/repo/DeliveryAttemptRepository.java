package com.hookrelay.repo;

import com.hookrelay.domain.DeliveryAttempt;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface DeliveryAttemptRepository extends JpaRepository<DeliveryAttempt, UUID> {
    List<DeliveryAttempt> findByJobIdOrderByAttemptNumberAsc(UUID jobId);
}
