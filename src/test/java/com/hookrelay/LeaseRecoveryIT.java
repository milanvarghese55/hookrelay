package com.hookrelay;

import com.hookrelay.worker.ClaimedJob;
import com.hookrelay.worker.JobClaimRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@TestPropertySource(properties = "hookrelay.worker.enabled=false")
class LeaseRecoveryIT extends AbstractIntegrationTest {

    @Autowired
    JobClaimRepository claims;

    @Autowired
    JdbcTemplate jdbc;

    UUID jobId;

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM delivery_attempts");
        jdbc.update("DELETE FROM delivery_jobs");
        jdbc.update("DELETE FROM events");
        jdbc.update("DELETE FROM webhook_endpoints");

        UUID endpointId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        jobId = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO webhook_endpoints (
                    id, name, target_url, secret, event_types, status, max_attempts, timeout_ms,
                    circuit_state, consecutive_failures, created_at, updated_at
                ) VALUES (?, 'lease', 'http://127.0.0.1/unused', 'whsec_x', ARRAY['*']::text[], 'ACTIVE', 5, 1000,
                    'CLOSED', 0, ?, ?)
                """, endpointId, Timestamp.from(now), Timestamp.from(now));
        jdbc.update("INSERT INTO events (id, event_type, payload, created_at) VALUES (?, 'demo.test', '{}'::jsonb, ?)",
                eventId, Timestamp.from(now));
        jdbc.update("""
                INSERT INTO delivery_jobs (
                    id, event_id, endpoint_id, status, attempt_count, max_attempts,
                    next_attempt_at, created_at, updated_at
                ) VALUES (?, ?, ?, 'PENDING', 0, 5, ?, ?, ?)
                """, jobId, eventId, endpointId, Timestamp.from(now), Timestamp.from(now), Timestamp.from(now));
    }

    @Test
    void expiredLeaseReturnsJobToPending() {
        List<ClaimedJob> claimed = claims.claimDueJobs("crashed-worker", 1, 30_000);
        assertThat(claimed).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT status FROM delivery_jobs WHERE id = ?", String.class, jobId))
                .isEqualTo("IN_FLIGHT");

        jdbc.update("UPDATE delivery_jobs SET locked_until = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(5)), jobId);

        int reaped = claims.reapExpiredLeases();
        assertThat(reaped).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM delivery_jobs WHERE id = ?", String.class, jobId))
                .isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT locked_by FROM delivery_jobs WHERE id = ?", String.class, jobId))
                .isNull();

        List<ClaimedJob> reclaimed = claims.claimDueJobs("recovery-worker", 1, 30_000);
        assertThat(reclaimed).hasSize(1);
        assertThat(reclaimed.getFirst().lockedBy()).isEqualTo("recovery-worker");
    }
}
