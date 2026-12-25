-- Phase 3B (FIX 3A): Idempotent Inbox table keyed by event_id (ON CONFLICT DO NOTHING)
CREATE TABLE IF NOT EXISTS fulfillment.inbox_events (
    event_id UUID PRIMARY KEY,
    event_type VARCHAR(100) NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
