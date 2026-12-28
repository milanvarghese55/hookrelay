CREATE TABLE webhook_endpoints (
    id UUID PRIMARY KEY,
    name VARCHAR(200) NOT NULL,
    target_url TEXT NOT NULL,
    secret VARCHAR(128) NOT NULL,
    previous_secret VARCHAR(128),
    previous_secret_expires_at TIMESTAMPTZ,
    event_types TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    max_attempts INT NOT NULL DEFAULT 8,
    timeout_ms INT NOT NULL DEFAULT 5000,
    circuit_state VARCHAR(20) NOT NULL DEFAULT 'CLOSED',
    consecutive_failures INT NOT NULL DEFAULT 0,
    circuit_opened_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT webhook_endpoints_status_chk CHECK (status IN ('ACTIVE', 'PAUSED')),
    CONSTRAINT webhook_endpoints_circuit_chk CHECK (circuit_state IN ('CLOSED', 'OPEN', 'HALF_OPEN')),
    CONSTRAINT webhook_endpoints_max_attempts_chk CHECK (max_attempts BETWEEN 1 AND 32),
    CONSTRAINT webhook_endpoints_timeout_chk CHECK (timeout_ms BETWEEN 100 AND 60000)
);

CREATE INDEX idx_endpoints_status ON webhook_endpoints (status);

CREATE TABLE events (
    id UUID PRIMARY KEY,
    idempotency_key VARCHAR(255),
    event_type VARCHAR(200) NOT NULL,
    payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX idx_events_idempotency_key
    ON events (idempotency_key)
    WHERE idempotency_key IS NOT NULL;

CREATE INDEX idx_events_created_at ON events (created_at DESC);
CREATE INDEX idx_events_type ON events (event_type);

CREATE TABLE delivery_jobs (
    id UUID PRIMARY KEY,
    event_id UUID NOT NULL REFERENCES events (id) ON DELETE CASCADE,
    endpoint_id UUID NOT NULL REFERENCES webhook_endpoints (id) ON DELETE CASCADE,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    attempt_count INT NOT NULL DEFAULT 0,
    max_attempts INT NOT NULL,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    locked_until TIMESTAMPTZ,
    locked_by VARCHAR(120),
    last_http_status INT,
    last_error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at TIMESTAMPTZ,
    CONSTRAINT delivery_jobs_status_chk CHECK (status IN ('PENDING', 'IN_FLIGHT', 'SUCCEEDED', 'DEAD_LETTER')),
    CONSTRAINT delivery_jobs_event_endpoint_uq UNIQUE (event_id, endpoint_id)
);

CREATE INDEX idx_jobs_claim
    ON delivery_jobs (next_attempt_at, created_at)
    WHERE status = 'PENDING';

CREATE INDEX idx_jobs_lease
    ON delivery_jobs (locked_until)
    WHERE status = 'IN_FLIGHT';

CREATE INDEX idx_jobs_endpoint_status ON delivery_jobs (endpoint_id, status);
CREATE INDEX idx_jobs_status ON delivery_jobs (status);
CREATE INDEX idx_jobs_created_at ON delivery_jobs (created_at DESC);

CREATE TABLE delivery_attempts (
    id UUID PRIMARY KEY,
    job_id UUID NOT NULL REFERENCES delivery_jobs (id) ON DELETE CASCADE,
    attempt_number INT NOT NULL,
    http_status INT,
    latency_ms INT NOT NULL,
    response_excerpt TEXT,
    error_excerpt TEXT,
    attempted_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_attempts_job ON delivery_attempts (job_id, attempt_number);
