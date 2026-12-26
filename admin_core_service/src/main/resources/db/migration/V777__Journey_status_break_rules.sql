-- Journey status rules ("What each status keeps"): breaks the journey status creates and ends
-- itself are marked, and a pause can keep only the content released before it started.
-- All nullable, no default: existing breaks keep their behaviour (null = staff break, access
-- from remove_access).
ALTER TABLE enrolment_break ADD COLUMN IF NOT EXISTS source VARCHAR(32);
ALTER TABLE enrolment_break ADD COLUMN IF NOT EXISTS materials_access VARCHAR(16);
ALTER TABLE enrolment_break ADD COLUMN IF NOT EXISTS recordings_access VARCHAR(16);
