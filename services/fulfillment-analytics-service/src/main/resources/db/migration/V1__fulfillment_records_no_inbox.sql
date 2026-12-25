-- Phase 3A (BEFORE FIX):
-- Intentionally NO fulfillment.inbox_events table and NO UNIQUE constraint on event_id!
-- Duplicate RabbitMQ deliveries will insert duplicate fulfillment records.
CREATE TABLE IF NOT EXISTS fulfillment.fulfillment_records (
    id UUID PRIMARY KEY,
    event_id UUID NOT NULL,
    policy_id UUID NOT NULL,
    user_id VARCHAR(64) NOT NULL,
    product_type VARCHAR(20) NOT NULL,
    amount NUMERIC(12, 2) NOT NULL,
    status VARCHAR(20) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
