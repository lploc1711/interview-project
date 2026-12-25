-- Phase 3B (FIX 4): Persist event schemaVersion and v2 optional multi-currency fields (with v1 defaults)
ALTER TABLE fulfillment.fulfillment_records
    ADD COLUMN IF NOT EXISTS schema_version INT NOT NULL DEFAULT 1,
    ADD COLUMN IF NOT EXISTS currency VARCHAR(10) NOT NULL DEFAULT 'USD',
    ADD COLUMN IF NOT EXISTS currency_rate NUMERIC(10, 4) NOT NULL DEFAULT 1.0000,
    ADD COLUMN IF NOT EXISTS settlement_currency VARCHAR(10) NOT NULL DEFAULT 'USD';
