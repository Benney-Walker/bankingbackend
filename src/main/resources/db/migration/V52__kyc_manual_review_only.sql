-- KYC documents are now reviewed by staff only: the OCR and automated check were removed
-- (owner, 2026-12-24). An upload goes straight to MANUAL_REVIEW, so any record still waiting
-- for the automated check joins the review list instead of waiting forever.
UPDATE member_kyc_records
SET status = 'MANUAL_REVIEW'
WHERE status = 'PENDING';

-- Their verification messages have no queue to go to any more; drop the ones not yet sent.
DELETE FROM outbox_events
WHERE routing_key = 'kyc_verification_routing_key'
  AND published_at IS NULL;
