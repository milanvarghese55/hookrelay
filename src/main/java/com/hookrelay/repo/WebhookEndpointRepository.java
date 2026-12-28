package com.hookrelay.repo;

import com.hookrelay.domain.WebhookEndpoint;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface WebhookEndpointRepository extends JpaRepository<WebhookEndpoint, UUID> {
}
