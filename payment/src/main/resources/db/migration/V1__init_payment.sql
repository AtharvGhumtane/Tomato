CREATE TABLE webhook_event (
    provider_event_id TEXT PRIMARY KEY,
    body_hash TEXT NOT NULL,
    order_id TEXT NOT NULL,
    amount BIGINT NOT NULL CHECK (amount >= 0),
    event_type TEXT NOT NULL,
    state TEXT NOT NULL CHECK (state IN ('PENDING_APPLY', 'SUCCEEDED', 'CANCELLED_REFUND_REQUIRED', 'AMOUNT_MISMATCH')),
    received_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX idx_webhook_event_state_updated ON webhook_event (state, updated_at);

CREATE TABLE payment (
    id TEXT PRIMARY KEY,
    provider_event_id TEXT NOT NULL UNIQUE REFERENCES webhook_event(provider_event_id),
    order_id TEXT NOT NULL,
    amount BIGINT NOT NULL CHECK (amount >= 0),
    state TEXT NOT NULL CHECK (state IN ('PENDING_APPLY', 'SUCCEEDED', 'CANCELLED_REFUND_REQUIRED', 'AMOUNT_MISMATCH')),
    manual_refund_required BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX idx_payment_order ON payment (order_id);
CREATE INDEX idx_payment_manual_refund ON payment (updated_at) WHERE manual_refund_required;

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
