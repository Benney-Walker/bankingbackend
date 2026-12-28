-- Financial settings start empty and must be set before other work (owner, 2026-12-28). The
-- credit union hasn't given its rules yet, so V31's stand-in values go: numbers become 0, the
-- withdrawal fee choices become NULL, and `configured` stays FALSE until a manager saves the
-- settings once. Until then the backend refuses other changes (409 FINANCIAL_SETTINGS_NOT_SET).
-- This replaces an earlier V54 (fee off) that was never merged.

ALTER TABLE financial_settings ADD COLUMN configured BOOLEAN NOT NULL DEFAULT FALSE;

-- Settings a manager already saved count as set and keep their values.
UPDATE financial_settings SET configured = TRUE WHERE updated_by IS NOT NULL;

-- An unset fee has no on/off or type yet; the daily limit may be 0 while unset. Saving still
-- requires every value and a daily limit above 0 (FinancialSettingsUpdateRequest).
ALTER TABLE financial_settings ALTER COLUMN withdrawal_fee_enabled DROP NOT NULL;
ALTER TABLE financial_settings ALTER COLUMN withdrawal_fee_type DROP NOT NULL;
ALTER TABLE financial_settings DROP CONSTRAINT financial_settings_withdrawal_daily_limit_check;
ALTER TABLE financial_settings
    ADD CONSTRAINT chk_withdrawal_daily_limit CHECK (withdrawal_daily_limit > 0 OR NOT configured);

-- A set row needs both fee choices.
ALTER TABLE financial_settings
    ADD CONSTRAINT chk_configured_fee_choices
        CHECK (NOT configured OR (withdrawal_fee_enabled IS NOT NULL AND withdrawal_fee_type IS NOT NULL));

UPDATE financial_settings
SET initial_share_amount       = 0,
    min_first_deposit          = 0,
    withdrawal_min_balance     = 0,
    withdrawal_daily_limit     = 0,
    withdrawal_fee_enabled     = NULL,
    withdrawal_fee_type        = NULL,
    withdrawal_fee_value       = 0,
    loan_min_membership_months = 0,
    version                    = version + 1,
    updated_at                 = now()
WHERE NOT configured;
