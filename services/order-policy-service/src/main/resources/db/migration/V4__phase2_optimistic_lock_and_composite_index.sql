-- Phase 2B (SOLUTIONS):
-- 1) Add optimistic locking version column + non-negative check constraint on orders.promo_quotas
ALTER TABLE orders.promo_quotas
    ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'chk_promo_remaining_non_negative'
    ) THEN
        ALTER TABLE orders.promo_quotas
            ADD CONSTRAINT chk_promo_remaining_non_negative CHECK (remaining_quota >= 0);
    END IF;
END $$;

-- 2) Composite B-Tree index following Equality (user_id, status) -> Sort/Range (created_at DESC)
CREATE INDEX IF NOT EXISTS idx_policies_user_status_created
    ON orders.policies (user_id, status, created_at DESC);

ANALYZE orders.policies;
