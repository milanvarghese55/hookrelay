# How HookRelay works

HookRelay is a small webhook delivery engine. A producer posts an event. HookRelay stores it, creates one delivery job per matching endpoint, and a pool of workers delivers those jobs over HTTP. PostgreSQL is both the system of record and the queue.

This document walks through each component, why it is built that way, and the interview follow-ups those choices usually trigger.

## 1. Process layout

One Spring Boot process serves:

- the REST API
- the ops dashboard and demo receiver
- the worker pool, lease reaper, and circuit-breaker ticker

PostgreSQL 16 holds endpoints, events, jobs, and attempts. Flyway owns the schema. That keeps local setup to `docker compose up --build`.

## 2. Endpoint registry and secret rotation

`POST /api/v1/endpoints` stores the target URL, subscribed event types (`*` means all), active/paused state, max attempts, timeout, and a generated `whsec_…` HMAC secret.

`POST /api/v1/endpoints/{id}/rotate-secret` moves the current secret to `previous_secret`, writes a new secret, and sets `previous_secret_expires_at` to now plus the grace window (24 hours by default). During that window every delivery is signed with **both** secrets. Consumers can deploy the new secret without dropping traffic, then the old signature simply stops being emitted.

Paused endpoints stay in the registry but receive no new claims. New events also skip paused endpoints at fan-out time.

## 3. Transactional ingest and idempotency

`POST /api/v1/events` accepts an optional `Idempotency-Key` header.

1. If the key already exists, HookRelay returns the original event with `duplicate: true` and does not enqueue more jobs.
2. Otherwise it inserts the event and one `PENDING` job per matching **active** endpoint in the **same database transaction**.
3. A unique partial index on `events.idempotency_key` closes the race where two retries arrive together. The loser sees a unique violation, rolls back, and reads the winner's row.

Without that transaction, a crash between "save event" and "enqueue jobs" would acknowledge an event that never delivers.

## 4. Claiming work with `SKIP LOCKED`

Workers do not push jobs through an in-memory queue. Each worker loops:

```sql
SELECT j.id
FROM delivery_jobs j
JOIN webhook_endpoints e ON e.id = j.endpoint_id
WHERE j.status = 'PENDING'
  AND j.next_attempt_at <= now()
  AND e.status = 'ACTIVE'
  AND e.circuit_state = 'CLOSED'
ORDER BY j.next_attempt_at, j.created_at
FOR UPDATE OF j SKIP LOCKED
LIMIT n;
```

`FOR UPDATE` locks the selected rows until the claiming transaction commits. `SKIP LOCKED` tells other workers to ignore rows that are already locked instead of waiting. Two workers therefore cannot claim the same job.

The same transaction then sets `status = IN_FLIGHT`, `locked_by`, and `locked_until = now() + lease`. The lease is a visibility timeout: the job is invisible to other workers until the lease expires or the worker finishes.

`HALF_OPEN` endpoints are claimed separately. HookRelay locks the endpoint row and admits at most one in-flight probe so a recovering consumer is not stampeded.

## 5. Crash recovery

If a worker dies after claiming a job, the row stays `IN_FLIGHT` until `locked_until` is in the past. The lease reaper runs on an interval and executes:

```sql
UPDATE delivery_jobs
SET status = 'PENDING', locked_until = NULL, locked_by = NULL, next_attempt_at = now()
WHERE status = 'IN_FLIGHT' AND locked_until < now();
```

That is the at-least-once guarantee. The original worker might have already POSTed successfully and crashed before marking `SUCCEEDED`. The recovered job will POST again. Consumers must de-duplicate on `X-HookRelay-Id`.

## 6. Signed HTTP delivery

Every outbound POST includes:

- `X-HookRelay-Id` — the delivery job id
- `X-HookRelay-Timestamp` — Unix seconds
- `X-HookRelay-Signature` — `t=<ts>,v1=<hex>`

The signed payload is `{timestamp}.{rawBody}`, HMAC-SHA256 with the endpoint secret. During rotation a second `v1=` value is appended for the previous secret.

`HmacSigner.verify(...)` recomputes the HMAC, compares with a constant-time equality check, and rejects timestamps outside the tolerance window (5 minutes by default). That window is what stops a captured request from being replayed tomorrow.

Each attempt is written to `delivery_attempts` with attempt number, HTTP status, latency, and a short response or error excerpt.

## 7. Retries, jitter, and the dead-letter queue

After an attempt HookRelay classifies the result:

| Outcome | Action |
| --- | --- |
| 2xx | `SUCCEEDED`, circuit success |
| 408, 429, 5xx, timeout, network error | retry if attempts remain |
| other 4xx (400/404/410/…) | `DEAD_LETTER` immediately |

Retry delay uses capped exponential backoff with **full jitter**:

```
ceiling = min(cap, base * 2^attempt)
delay   = random(0, ceiling)
```

If the consumer sent `Retry-After`, that value is used (still capped). Full jitter spreads a thundering herd: when a consumer comes back, retries do not all fire on the same second.

When `attempt_count` reaches `max_attempts`, the job becomes `DEAD_LETTER`. Operators can replay one job or every dead-lettered job for an endpoint. Replay resets the attempt counter and returns the job to `PENDING`.

## 8. Per-endpoint circuit breaker

A dead consumer should not occupy the worker pool. Each endpoint stores `circuit_state` and `consecutive_failures`.

- Retryable failures increment the counter.
- At the threshold (5 by default) the circuit opens and claim queries skip that endpoint.
- After cooldown the ticker moves `OPEN → HALF_OPEN`.
- One probe is allowed. Success closes the circuit. Failure opens it again.

Terminal 4xx responses do **not** trip the breaker. Those usually mean the payload or URL is wrong, not that the consumer is down.

## 9. Dashboard and demo receiver

`/` is a static ops page. It polls queue metrics, endpoint circuit state, and recent deliveries, and can send a test event or replay the DLQ.

`/demo/receiver` is a built-in consumer with four modes: 200, 500, 429 (`Retry-After: 1`), and slow latency. That is enough to watch retries, breaker trips, and replay without standing up another service.

## 10. Observability

Actuator exposes `/actuator/health` and `/actuator/prometheus`. Micrometer records claim counts, delivery successes, retries, dead letters, reaped leases, and delivery latency. Queue depth gauges are scraped from PostgreSQL.

## Design choices worth defending

**Why PostgreSQL instead of Kafka or SQS?** Ingest and fan-out need a transaction. The queue is the same database, so there is no dual-write. `SKIP LOCKED` is a well-understood competing-consumer pattern. The trade-off is that very large fleets will eventually want a broker or partitioned queues.

**Why leases instead of "delete on claim"?** A crash after claim must not lose the job. The lease makes in-flight work visible again without a distributed lock service.

**Why at-least-once?** The worker cannot atomically commit "consumer processed this" and "HookRelay marked success" across two systems. At-least-once plus consumer idempotency is the honest contract.

## Interview Q&A

### At-least-once vs exactly-once?

Exactly-once *delivery* over HTTP is not a property the sender can provide alone. The sender can retry until it records success, which is at-least-once, or give up after one try, which is at-most-once. Exactly-once *processing* is an application property: the consumer stores `X-HookRelay-Id` and ignores duplicates. HookRelay chooses at-least-once because losing a paid-invoice webhook is worse than delivering it twice to an idempotent consumer.

### Why `SKIP LOCKED` instead of a message broker?

A broker shines when many independent consumers need fan-out, replay logs, or cross-region streaming. HookRelay's hard requirement is "the event row and its jobs commit together." PostgreSQL gives that for free. `SKIP LOCKED` lets many workers compete without blocking each other. The costs are polling, vacuum/index maintenance, and a single primary as the throughput ceiling. If ingest volume outgrew one primary, the next step would be partitioning jobs or moving delivery to a broker **after** the transactional outbox write.

### What is a thundering herd, and why full jitter?

If a consumer is down for a minute, hundreds of jobs share similar `next_attempt_at` values. When the consumer recovers, those retries arrive together and knock it over again. Exponential backoff spaces attempts out; **full jitter** randomizes each delay across `[0, ceiling]` so the herd spreads. Equal jitter or no jitter still clusters retries. Honoring `Retry-After` lets the consumer set the pace when it is merely overloaded.

### How do HMAC signatures stop replay attacks?

The signature covers the timestamp and the raw body. An attacker who captures a request cannot change the body without breaking the HMAC, and cannot reuse the request after the tolerance window because the verifier rejects stale timestamps. TLS still matters: HMAC authenticates the payload, it does not encrypt it. Secret rotation with dual signatures avoids a flag day when the consumer updates its verifier.

### How does a circuit breaker differ from retries?

Retries help one job survive a brief blip. A circuit breaker protects the **system** from a consumer that is down hard. Without it, workers keep claiming that endpoint's jobs, waiting for timeouts, and delaying healthy endpoints. Open means "stop sending." Half-open means "try one probe." Closed means "resume normal traffic."

### Where does this design bottleneck as it scales?

1. **PostgreSQL write rate** on `delivery_jobs` and `delivery_attempts`. Indexes on `(status, next_attempt_at)` and lease columns matter; autovacuum must keep up.
2. **Worker HTTP concurrency.** Slow consumers occupy workers until timeout. Circuit breakers and per-endpoint isolation help; a bulkhead per endpoint would help more.
3. **Claim query contention.** `SKIP LOCKED` avoids blocking, but a huge `PENDING` backlog still makes the ordered index scan hotter. Partitioning by endpoint or time is the usual next step.
4. **Single process.** The API and workers share a JVM today. Splitting ingest nodes from worker nodes is straightforward because coordination already lives in PostgreSQL.

### What happens if the worker succeeds at HTTP but crashes before the DB update?

The lease expires, the reaper returns the job to `PENDING`, and another worker delivers again. That duplicate is expected. The attempt log may miss the crashed attempt; the successful retry still records a later attempt. Consumers that key off `X-HookRelay-Id` stay correct.

### Why record every attempt?

Retries without an audit log are impossible to debug. `delivery_attempts` answers "did we try, what did the consumer return, how long did it take?" Replay does not delete history; it starts a new attempt sequence after resetting the job counters.
