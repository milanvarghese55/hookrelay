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
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@TestPropertySource(properties = "hookrelay.worker.enabled=false")
class SkipLockedConcurrencyIT extends AbstractIntegrationTest {

    @Autowired
    JobClaimRepository claims;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM delivery_attempts");
        jdbc.update("DELETE FROM delivery_jobs");
        jdbc.update("DELETE FROM events");
        jdbc.update("DELETE FROM webhook_endpoints");

        UUID endpointId = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO webhook_endpoints (
                    id, name, target_url, secret, event_types, status, max_attempts, timeout_ms,
                    circuit_state, consecutive_failures, created_at, updated_at
                ) VALUES (?, 'skip', 'http://127.0.0.1/unused', 'whsec_x', ARRAY['*']::text[], 'ACTIVE', 5, 1000,
                    'CLOSED', 0, ?, ?)
                """, endpointId, Timestamp.from(now), Timestamp.from(now));

        for (int i = 0; i < 80; i++) {
            UUID eventId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO events (id, event_type, payload, created_at)
                    VALUES (?, 'demo.test', '{}'::jsonb, ?)
                    """, eventId, Timestamp.from(now));
            jdbc.update("""
                    INSERT INTO delivery_jobs (
                        id, event_id, endpoint_id, status, attempt_count, max_attempts,
                        next_attempt_at, created_at, updated_at
                    ) VALUES (?, ?, ?, 'PENDING', 0, 5, ?, ?, ?)
                    """, UUID.randomUUID(), eventId, endpointId, Timestamp.from(now), Timestamp.from(now), Timestamp.from(now));
        }
    }

    @Test
    void concurrentWorkersNeverClaimTheSameJob() throws Exception {
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        Set<UUID> claimed = ConcurrentHashMap.newKeySet();
        List<Throwable> errors = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            String workerId = "worker-" + i;
            pool.submit(() -> {
                try {
                    start.await();
                    while (true) {
                        List<ClaimedJob> batch = claims.claimDueJobs(workerId, 5, 10_000);
                        if (batch.isEmpty()) {
                            break;
                        }
                        for (ClaimedJob job : batch) {
                            if (!claimed.add(job.id())) {
                                throw new IllegalStateException("duplicate claim of " + job.id());
                            }
                        }
                    }
                } catch (Throwable t) {
                    synchronized (errors) {
                        errors.add(t);
                    }
                }
            });
        }

        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(20, TimeUnit.SECONDS)).isTrue();
        assertThat(errors).isEmpty();
        assertThat(claimed).hasSize(80);

        Integer inFlight = jdbc.queryForObject("SELECT COUNT(*) FROM delivery_jobs WHERE status = 'IN_FLIGHT'", Integer.class);
        Integer pending = jdbc.queryForObject("SELECT COUNT(*) FROM delivery_jobs WHERE status = 'PENDING'", Integer.class);
        assertThat(inFlight).isEqualTo(80);
        assertThat(pending).isEqualTo(0);
    }
}
