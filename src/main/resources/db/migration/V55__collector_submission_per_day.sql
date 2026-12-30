-- One submission per collector per day (owner, 2026-12-30): a collector who missed a day submits
-- it on its own later, and each day is approved separately. collection_date is the day the
-- submission covers (the phone's day of its payments); submitted_at stays when it was sent.

ALTER TABLE collector_submission ADD COLUMN collection_date DATE;

-- Earlier submissions covered everything not yet handed in; they're dated by when they were sent.
-- Approved submissions are final (trg_collector_submission_final), so the guard is lifted only
-- for this one backfill.
ALTER TABLE collector_submission DISABLE TRIGGER trg_collector_submission_final;
UPDATE collector_submission SET collection_date = submitted_at::date;
ALTER TABLE collector_submission ENABLE TRIGGER trg_collector_submission_final;

ALTER TABLE collector_submission ALTER COLUMN collection_date SET NOT NULL;
CREATE UNIQUE INDEX ux_collector_submission_day ON collector_submission (collector_id, collection_date);
