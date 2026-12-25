-- Phase 2A (BEFORE FIX): Intentionally NO composite B-Tree index on (user_id, status, created_at)
CREATE TABLE IF NOT EXISTS orders.policies (
    id UUID PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    product_type VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL,
    premium_amount NUMERIC(12, 2) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
