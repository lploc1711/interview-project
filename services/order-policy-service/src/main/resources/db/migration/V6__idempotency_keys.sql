-- Phase 3B (FIX 1): Database-backed Idempotency Keys with unique (user_id, idempotency_key)
CREATE TABLE IF NOT EXISTS orders.idempotency_keys (
    id UUID PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    status VARCHAR(20) NOT NULL,
    http_status INT,
    response_body TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_user_idempotency_key UNIQUE (user_id, idempotency_key)
);
