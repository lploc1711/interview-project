-- Phase 2A (BEFORE FIX): Intentionally NO version column / optimistic locking yet
CREATE TABLE IF NOT EXISTS orders.promo_quotas (
    id UUID PRIMARY KEY,
    code VARCHAR(50) UNIQUE NOT NULL,
    discount_percent INT NOT NULL,
    remaining_quota INT NOT NULL
);

INSERT INTO orders.promo_quotas (id, code, discount_percent, remaining_quota)
VALUES ('11111111-1111-1111-1111-111111111111', 'DISCOVER20', 20, 5)
ON CONFLICT (code) DO NOTHING;

CREATE TABLE IF NOT EXISTS orders.products (
    id UUID PRIMARY KEY,
    code VARCHAR(30) UNIQUE NOT NULL,
    name VARCHAR(100) NOT NULL,
    product_type VARCHAR(20) NOT NULL,
    base_annual_rate NUMERIC(6, 4) NOT NULL,
    description TEXT NOT NULL
);

INSERT INTO orders.products (id, code, name, product_type, base_annual_rate, description)
VALUES
    ('22222222-2222-2222-2222-222222222201', 'HEALTH-PLUS', 'InsurPay Health Plus', 'HEALTH', 0.0180, 'Comprehensive outpatient, inpatient, and preventive health coverage'),
    ('22222222-2222-2222-2222-222222222202', 'AUTO-SHIELD', 'InsurPay Auto Shield', 'AUTO', 0.0250, 'Full collision, theft, and third-party liability auto insurance'),
    ('22222222-2222-2222-2222-222222222203', 'TRAVEL-SAFE', 'InsurPay Travel Safe', 'TRAVEL', 0.0120, 'Global emergency medical, trip cancellation, and baggage protection')
ON CONFLICT (code) DO NOTHING;
