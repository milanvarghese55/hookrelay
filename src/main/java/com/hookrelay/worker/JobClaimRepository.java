package com.hookrelay.worker;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Repository
public class JobClaimRepository {

    private final JdbcTemplate jdbc;

    public JobClaimRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Claims due jobs with {@code SELECT ... FOR UPDATE SKIP LOCKED} and stamps a visibility lease.
     * HALF_OPEN endpoints admit at most one in-flight probe.
     */
    @Transactional
    public List<ClaimedJob> claimDueJobs(String workerId, int batchSize, long leaseMs) {
        Instant now = Instant.now();
        Instant lockedUntil = now.plusMillis(leaseMs);
        List<ClaimedJob> claimed = new ArrayList<>();
        claimed.addAll(claimClosed(workerId, batchSize, now, lockedUntil));
        int remaining = batchSize - claimed.size();
        if (remaining > 0) {
            claimed.addAll(claimHalfOpenProbes(workerId, remaining, now, lockedUntil));
        }
        return claimed;
    }

    private List<ClaimedJob> claimClosed(String workerId, int batchSize, Instant now, Instant lockedUntil) {
        List<UUID> ids = jdbc.query("""
                        SELECT j.id
                        FROM delivery_jobs j
                        JOIN webhook_endpoints e ON e.id = j.endpoint_id
                        WHERE j.status = 'PENDING'
                          AND j.next_attempt_at <= ?
                          AND e.status = 'ACTIVE'
                          AND e.circuit_state = 'CLOSED'
                        ORDER BY j.next_attempt_at, j.created_at
                        FOR UPDATE OF j SKIP LOCKED
                        LIMIT ?
                        """,
                (rs, rowNum) -> rs.getObject("id", UUID.class),
                Timestamp.from(now),
                batchSize);
        return markClaimed(ids, workerId, lockedUntil, now);
    }

    private List<ClaimedJob> claimHalfOpenProbes(String workerId, int limit, Instant now, Instant lockedUntil) {
        List<UUID> endpointIds = jdbc.query("""
                        SELECT e.id
                        FROM webhook_endpoints e
                        WHERE e.status = 'ACTIVE'
                          AND e.circuit_state = 'HALF_OPEN'
                          AND NOT EXISTS (
                              SELECT 1 FROM delivery_jobs x
                              WHERE x.endpoint_id = e.id AND x.status = 'IN_FLIGHT'
                          )
                        FOR UPDATE OF e SKIP LOCKED
                        LIMIT ?
                        """,
                (rs, rowNum) -> rs.getObject("id", UUID.class),
                limit);

        List<ClaimedJob> claimed = new ArrayList<>();
        for (UUID endpointId : endpointIds) {
            List<UUID> jobIds = jdbc.query("""
                            SELECT j.id
                            FROM delivery_jobs j
                            WHERE j.endpoint_id = ?
                              AND j.status = 'PENDING'
                              AND j.next_attempt_at <= ?
                            ORDER BY j.next_attempt_at, j.created_at
                            FOR UPDATE OF j SKIP LOCKED
                            LIMIT 1
                            """,
                    (rs, rowNum) -> rs.getObject("id", UUID.class),
                    endpointId,
                    Timestamp.from(now));
            claimed.addAll(markClaimed(jobIds, workerId, lockedUntil, now));
        }
        return claimed;
    }

    private List<ClaimedJob> markClaimed(List<UUID> ids, String workerId, Instant lockedUntil, Instant now) {
        if (ids.isEmpty()) {
            return List.of();
        }
        List<ClaimedJob> claimed = new ArrayList<>();
        for (UUID id : ids) {
            jdbc.update("""
                            UPDATE delivery_jobs
                            SET status = 'IN_FLIGHT',
                                locked_until = ?,
                                locked_by = ?,
                                updated_at = ?
                            WHERE id = ?
                            """,
                    Timestamp.from(lockedUntil),
                    workerId,
                    Timestamp.from(now),
                    id);
            claimed.addAll(jdbc.query("""
                            SELECT id, event_id, endpoint_id, attempt_count, max_attempts, locked_until, locked_by
                            FROM delivery_jobs WHERE id = ?
                            """,
                    (rs, rowNum) -> new ClaimedJob(
                            rs.getObject("id", UUID.class),
                            rs.getObject("event_id", UUID.class),
                            rs.getObject("endpoint_id", UUID.class),
                            rs.getInt("attempt_count"),
                            rs.getInt("max_attempts"),
                            rs.getTimestamp("locked_until").toInstant(),
                            rs.getString("locked_by")
                    ),
                    id));
        }
        return claimed;
    }

    @Transactional
    public int reapExpiredLeases() {
        Instant now = Instant.now();
        return jdbc.update("""
                        UPDATE delivery_jobs
                        SET status = 'PENDING',
                            locked_until = NULL,
                            locked_by = NULL,
                            next_attempt_at = ?,
                            last_error = COALESCE(last_error, 'lease expired; worker crash recovery'),
                            updated_at = ?
                        WHERE status = 'IN_FLIGHT'
                          AND locked_until < ?
                        """,
                Timestamp.from(now),
                Timestamp.from(now),
                Timestamp.from(now));
    }
}
