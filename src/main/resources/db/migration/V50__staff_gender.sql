-- The first manager's gender, sent by the company backend to set-up-server (owner decision
-- 2026-12-22: store it). Optional, because add-staff doesn't collect it.
ALTER TABLE staffs
    ADD COLUMN gender VARCHAR(10),
    ADD CONSTRAINT staffs_gender_known CHECK (gender IN ('MALE', 'FEMALE'));
