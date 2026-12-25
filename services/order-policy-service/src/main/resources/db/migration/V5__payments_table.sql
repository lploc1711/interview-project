-- Phase 3A (BEFORE FIX):
-- Intentionally NO orders.idempotency_keys table (and NO unique constraint on idempotency_key)
-- Intentionally NO orders.outbox_events table (naive dual-write straight to RabbitMQ)
CREATE TABLE IF NOT EXISTS orders.payments (
    id UUID PRIMARY KEY,
    policy_id UUID NOT NULL,
    user_id VARCHAR(64) NOT NULL,
    product_type VARCHAR(20) NOT NULL,
    amount NUMERIC(12, 2) NOT NULL,
    currency VARCHAR(10) NOT NULL DEFAULT 'USD',
    status VARCHAR(20) NOT NULL,
    idempotency_key VARCHAR(128),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
