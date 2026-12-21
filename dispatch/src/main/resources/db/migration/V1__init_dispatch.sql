CREATE TABLE rider (
    id TEXT PRIMARY KEY,
    capacity INT NOT NULL CHECK (capacity BETWEEN 1 AND 20),
    used_slots INT NOT NULL DEFAULT 0 CHECK (used_slots >= 0 AND used_slots <= capacity),
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX idx_rider_enabled_id ON rider (enabled, id);
