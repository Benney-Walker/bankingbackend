-- The withdrawal fee starts off (owner, 2026-12-28). V31 seeded it on at GHS 2.00 as a stand-in,
-- but the credit union hasn't said whether it charges one; a manager turns it on and sets the
-- type and amount in the financial settings. Only the untouched seed row changes: once anyone
-- has saved the settings (updated_by is set), their choice stays. The version moves so a copy
-- read before this change can't be saved over it.
UPDATE financial_settings
SET withdrawal_fee_enabled = FALSE,
    version                = version + 1,
    updated_at             = now()
WHERE id = 1
  AND updated_by IS NULL;
