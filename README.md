# HookRelay

Reliable webhook delivery and a PostgreSQL-backed distributed job queue.

![HookRelay ops dashboard delivering, retrying, and replaying a signed webhook](docs/demo.gif)

Live ops dashboard against PostgreSQL: create the demo endpoint, ingest an event, inspect the HMAC-SHA256 signature, watch retries exhaust into the dead-letter queue, then replay.

HookRelay accepts events, fans them out to subscribed HTTPS endpoints, signs every POST with HMAC-SHA256, retries transient failures with full-jitter backoff, isolates dead consumers with a per-endpoint circuit breaker, and parks exhausted work in a dead-letter queue that operators can replay.

## Architecture

```mermaid
flowchart LR
  Producer["Producer"] -->|"POST /api/v1/events + Idempotency-Key"| API["HookRelay API"]
  API -->|"same DB transaction"| PG[(PostgreSQL 16)]
  PG --> Jobs["delivery_jobs"]
  Workers["Worker pool"] -->|"SELECT ... FOR UPDATE SKIP LOCKED"| Jobs
  Workers -->|"HMAC signed POST"| Consumer["Consumer endpoint"]
  Workers --> Attempts["delivery_attempts"]
  Reaper["Lease reaper"] -->|"expired locked_until"| Jobs
  Breaker["Circuit breaker"] --> Jobs
  Jobs -->|"max attempts"| DLQ["DEAD_LETTER"]
  DLQ -->|"replay"| Jobs
  Dash["Ops dashboard /"] --> API
```

Ingestion writes the event and one `PENDING` job per matching active endpoint in a single transaction. Workers claim due jobs with `FOR UPDATE SKIP LOCKED`, stamp a visibility lease (`locked_until`, `locked_by`), deliver, and record the attempt. If a worker dies mid-flight, the reaper returns the expired lease to `PENDING` (at-least-once delivery).

## Quickstart

```bash
docker compose up --build
```

Then open:

- Ops dashboard: http://localhost:8080/
- Swagger UI: http://localhost:8080/swagger-ui.html
- Prometheus: http://localhost:8080/actuator/prometheus
- Demo receiver: http://localhost:8080/demo/receiver

On the dashboard, send a test event, flip the demo receiver to **500 Fail** or **429 Rate Limit**, watch retries and the circuit breaker, then replay the dead-letter queue.

Local development without the app container:

```bash
docker compose up -d postgres
./mvnw spring-boot:run
```

## API

| Method | Path | Purpose |
| --- | --- | --- |
| `POST` | `/api/v1/endpoints` | Register an endpoint; response includes the signing secret |
| `GET` | `/api/v1/endpoints` | List endpoints |
| `GET` | `/api/v1/endpoints/{id}` | Get one endpoint |
| `PATCH` | `/api/v1/endpoints/{id}` | Update URL, subscriptions, pause/resume, retries, timeout |
| `DELETE` | `/api/v1/endpoints/{id}` | Delete an endpoint and its jobs |
| `POST` | `/api/v1/endpoints/{id}/rotate-secret` | Rotate secret; previous secret stays valid for the grace window |
| `POST` | `/api/v1/events` | Ingest an event; optional `Idempotency-Key` header |
| `GET` | `/api/v1/events/{id}` | Fetch an event and its delivery job ids |
| `GET` | `/api/v1/deliveries` | Recent delivery jobs |
| `GET` | `/api/v1/deliveries/{id}/attempts` | Attempt audit log |
| `POST` | `/api/v1/deliveries/{id}/replay` | Replay one dead-lettered job |
| `POST` | `/api/v1/endpoints/{id}/dlq/replay` | Replay every dead-lettered job for an endpoint |
| `POST` | `/api/v1/signatures/verify` | Verify a Stripe-style signature |

Outbound deliveries include:

- `X-HookRelay-Id`
- `X-HookRelay-Timestamp`
- `X-HookRelay-Signature: t=<unix_ts>,v1=<hmac_sha256_hex>` (plus a second `v1=` during secret rotation)

## Delivery semantics

- **Idempotent ingest.** A unique partial index on `events.idempotency_key` makes producer retries return the original event and skip a second fan-out.
- **At-least-once delivery.** Leases plus the reaper recover crashed workers. Consumers should treat `X-HookRelay-Id` as an idempotency key.
- **Retries.** 5xx, 408, 429, timeouts, and network errors retry with capped exponential backoff and full jitter. `Retry-After` is honored when present. Other 4xx responses go straight to `DEAD_LETTER`.
- **Circuit breaker.** Consecutive retryable failures trip `CLOSED → OPEN`. After cooldown the endpoint enters `HALF_OPEN` and admits a single probe. Success closes the circuit; failure opens it again.

## Tests

```bash
./mvnw test
```

The suite includes unit tests for HMAC signing, backoff/jitter bounds, and circuit-breaker transitions, plus Testcontainers tests against PostgreSQL 16 for idempotency, concurrent `SKIP LOCKED` claiming, lease crash recovery, retry → DLQ → replay, and the circuit-breaker lifecycle.

## Measured k6 benchmarks

These numbers were recorded on 2026-12-28 against a live HookRelay process and PostgreSQL 16. They are measurements, not estimates.

**Environment**

- Host: 4 vCPU, x86_64 Linux
- PostgreSQL 16 running in Docker (`postgres:16`)
- HookRelay: Java 21 / Spring Boot 3.5.16, 8 worker threads
- Load generator: k6 v2.4.0
- Demo receiver in `SUCCESS` mode on the same process

**Ingestion** (`benchmarks/ingestion.js`, 20 VUs, 20s)

| Metric | Measured value |
| --- | --- |
| Events ingested | 17,133 |
| Throughput | 855.52 events/s |
| HTTP error rate | 0.00% (0 / 17,135 requests) |
| `http_req_duration` p50 / p95 / p99 | 22.17 ms / 33.27 ms / 40.67 ms |
| Queue immediately after the run | pending 45,319 · in-flight 34 · succeeded 44,027 · dead-letter 0 |
| Queue after drain | pending 0 · in-flight 0 · succeeded 89,358 · dead-letter 0 · events 36,113 |

The succeeded-job count is higher than the ingested-event count because earlier demo endpoints subscribed to `*` were still active, so each event fanned out to more than one job.

**End-to-end delivery** (`benchmarks/delivery.js`, 8 VUs, 20s; each iteration waits until the job is `SUCCEEDED`)

| Metric | Measured value |
| --- | --- |
| Successful end-to-end deliveries | 2,365 |
| Throughput | 117.62 deliveries/s |
| Error rate | 0.00% (0 failed checks / 4,731) |
| End-to-end latency p50 / p95 / p99 | 58 ms / 110 ms / 209 ms |
| Queue after the run | pending 0 · in-flight 0 · succeeded 96,453 · dead-letter 0 · events 38,478 |

Reproduce:

```bash
./benchmarks/run.sh
```

## Engineering trade-offs

- **PostgreSQL as the queue.** `SKIP LOCKED` keeps the operational surface small and makes ingest + fan-out transactional. A dedicated broker would scale consumers further, at the cost of a second system and a dual-write problem.
- **At-least-once, not exactly-once.** Exactly-once delivery across an HTTP boundary is not available without consumer cooperation. HookRelay makes duplicates safe to detect and documents that contract.
- **Polling workers.** A 200 ms poll is simple and recovers quickly. `LISTEN/NOTIFY` could cut idle latency later.
- **Secrets at rest.** Signing secrets are stored in PostgreSQL so workers can HMAC payloads. Production deployments should encrypt the column or use a KMS.
- **No auth on the demo API.** The portfolio build keeps the API open so `docker compose up` is immediately usable. A real deployment needs authentication, authorization, and tenant isolation.

See [HOW_IT_WORKS.md](HOW_IT_WORKS.md) for a component-by-component walkthrough and interview Q&A.
