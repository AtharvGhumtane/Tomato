CREATE TABLE dispatch_job (
    order_id TEXT PRIMARY KEY,
    status TEXT NOT NULL CHECK (status IN ('SEARCHING', 'OFFERED', 'ASSIGNED', 'CANCELLED', 'COMPLETED')),
    pickup_lat DOUBLE PRECISION,
    pickup_lng DOUBLE PRECISION,
    order_version BIGINT NOT NULL DEFAULT 0,
    search_round INT NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ,
    lease_until TIMESTAMPTZ,
    lease_owner TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX idx_dispatch_job_searching ON dispatch_job (next_attempt_at) WHERE status = 'SEARCHING';

CREATE TABLE offer (
    id TEXT PRIMARY KEY,
    order_id TEXT NOT NULL REFERENCES dispatch_job(order_id),
    rider_id TEXT NOT NULL REFERENCES rider(id),
    round INT NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('PENDING', 'ACCEPTED', 'EXPIRED', 'REJECTED', 'CANCELLED')),
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE UNIQUE INDEX uq_offer_pending_order ON offer (order_id) WHERE status = 'PENDING';
CREATE UNIQUE INDEX uq_offer_order_rider_round ON offer (order_id, rider_id, round);
CREATE INDEX idx_offer_rider_status_exp ON offer (rider_id, status, expires_at);
CREATE INDEX idx_offer_pending_exp ON offer (expires_at) WHERE status = 'PENDING';

CREATE TABLE assignment (
    id TEXT PRIMARY KEY,
    order_id TEXT NOT NULL REFERENCES dispatch_job(order_id),
    rider_id TEXT NOT NULL REFERENCES rider(id),
    offer_id TEXT NOT NULL UNIQUE REFERENCES offer(id),
    status TEXT NOT NULL CHECK (status IN ('ACTIVE', 'RELEASED', 'CANCELLED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    released_at TIMESTAMPTZ
);

CREATE UNIQUE INDEX uq_assignment_active_order ON assignment (order_id) WHERE status = 'ACTIVE';
CREATE INDEX idx_assignment_rider_status ON assignment (rider_id, status);

CREATE TABLE dispatch_audit (
    id TEXT PRIMARY KEY,
    order_id TEXT NOT NULL,
    rider_id TEXT,
    action TEXT NOT NULL,
    details JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX idx_dispatch_audit_order_created ON dispatch_audit (order_id, created_at);

CREATE TABLE outbox (
    id UUID PRIMARY KEY,
    event_type TEXT NOT NULL,
    aggregate_id TEXT NOT NULL,
    aggregate_version BIGINT,
    routing_key TEXT NOT NULL,
    payload JSONB NOT NULL,
    correlation_id TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    published_at TIMESTAMPTZ,
    attempts INT NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    last_error TEXT
);

CREATE INDEX idx_outbox_unpublished ON outbox (next_attempt_at, created_at) WHERE published_at IS NULL;

CREATE TABLE inbox (
    consumer TEXT NOT NULL,
    event_id UUID NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (consumer, event_id)
);
