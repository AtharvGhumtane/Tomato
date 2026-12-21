CREATE TABLE identity (
    id TEXT PRIMARY KEY,
    role TEXT NOT NULL CHECK (role IN ('CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN')),
    login TEXT UNIQUE,
    password_hash TEXT,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX idx_identity_role_id ON identity (role, id);

CREATE TABLE eval_batch (
    id TEXT PRIMARY KEY,
    request_key TEXT UNIQUE,
    request_hash TEXT NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('RUNNING', 'COMPLETE', 'FAILED')),
    request JSONB NOT NULL,
    response_ids JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX idx_eval_batch_status_updated ON eval_batch (status, updated_at);

CREATE TABLE eval_actor (
    batch_id TEXT NOT NULL REFERENCES eval_batch(id),
    ordinal INT NOT NULL,
    identity_id TEXT NOT NULL UNIQUE REFERENCES identity(id),
    role TEXT NOT NULL,
    provisioned BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (batch_id, role, ordinal)
);

CREATE INDEX idx_eval_actor_batch_provisioned ON eval_actor (batch_id, provisioned);
