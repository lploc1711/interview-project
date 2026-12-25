-- Phase 3B (FIX 2): Transactional Outbox table with partial index for fast FOR UPDATE SKIP LOCKED polling
CREATE TABLE IF NOT EXISTS orders.outbox_events (
    id UUID PRIMARY KEY,
    event_id UUID UNIQUE NOT NULL,
    aggregate_type VARCHAR(50) NOT NULL,
    aggregate_id UUID NOT NULL,
    event_type VARCHAR(100) NOT NULL,
    routing_key VARCHAR(100) NOT NULL,
    schema_version INT NOT NULL DEFAULT 1,
    payload TEXT NOT NULL,
    trace_context VARCHAR(255),
    status VARCHAR(20) NOT NULL DEFAULT 'NEW',
    retry_count INT NOT NULL DEFAULT 0,
    last_error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_outbox_events_new_created
    ON orders.outbox_events (created_at ASC)
    WHERE status = 'NEW';
