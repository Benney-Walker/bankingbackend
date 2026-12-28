-- An optional idempotency key on member registration and loan applications (owner, 2026-12-28),
-- so a retry after a lost answer gets the first record back instead of a conflict. Existing rows
-- have none; PostgreSQL lets many rows share NULL under a unique index.
ALTER TABLE member ADD COLUMN idempotency_key VARCHAR(100);
CREATE UNIQUE INDEX ux_member_idempotency_key ON member (idempotency_key);

ALTER TABLE loan_application ADD COLUMN idempotency_key VARCHAR(100);
CREATE UNIQUE INDEX ux_loan_application_idempotency_key ON loan_application (idempotency_key);
