-- Seed 120,000 realistic policies into orders.policies to expose Seq Scan + Sort without indexing
DO $$
DECLARE
    existing_count BIGINT;
BEGIN
    SELECT COUNT(*) INTO existing_count FROM orders.policies;
    IF existing_count < 100000 THEN
        INSERT INTO orders.policies (id, user_id, product_type, status, premium_amount, created_at)
        SELECT
            gen_random_uuid(),
            'user-' || LPAD(((g % 500) + 1)::TEXT, 3, '0'),
            (ARRAY['HEALTH', 'AUTO', 'TRAVEL'])[(g % 3) + 1],
            (ARRAY['PENDING', 'ISSUED', 'CANCELLED', 'EXPIRED'])[(g % 4) + 1],
            ROUND((150 + (random() * 2500))::NUMERIC, 2),
            now() - ((random() * 365)::INT || ' days')::INTERVAL - ((random() * 86400)::INT || ' seconds')::INTERVAL
        FROM generate_series(1, 120000) AS g;
    END IF;
END $$;

ANALYZE orders.policies;
