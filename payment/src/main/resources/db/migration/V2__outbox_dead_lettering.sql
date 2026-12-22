ALTER TABLE outbox ADD COLUMN dead_lettered_at TIMESTAMPTZ;

DROP INDEX idx_outbox_unpublished;
CREATE INDEX idx_outbox_unpublished
    ON outbox (next_attempt_at, created_at)
    WHERE published_at IS NULL AND dead_lettered_at IS NULL;
