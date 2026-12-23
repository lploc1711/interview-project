CREATE TABLE IF NOT EXISTS orders.quotes (
    id UUID PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    product_type VARCHAR(20) NOT NULL,
    coverage_amount NUMERIC(12, 2) NOT NULL,
    monthly_premium NUMERIC(12, 2) NOT NULL,
    total_premium NUMERIC(12, 2) NOT NULL,
    valid_until TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
