-- Lead status hierarchy: a status may sit under a top-level status (a stage),
-- e.g. Lost > Fees too high. Two levels only, enforced in LeadStatusService.
--
--   parent_id      the stage this sub-status belongs to; NULL for a stage or a standalone status
--   group_key      the row's own status_key for a top-level row, the parent's status_key for a
--                  sub-status. Outcome checks (closed, converted, lost) compare on group_key so a
--                  sub-status behaves like its stage; breakdowns keep grouping on status_key.
--   require_child  manual status changes must pick a sub-status of this stage
--
-- Additive: every existing row becomes a standalone status with group_key = status_key,
-- so no report, filter or rule changes until an institute creates a sub-status.

ALTER TABLE lead_status ADD COLUMN IF NOT EXISTS parent_id TEXT NULL;
ALTER TABLE lead_status ADD COLUMN IF NOT EXISTS group_key VARCHAR(100);
ALTER TABLE lead_status ADD COLUMN IF NOT EXISTS require_child BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE lead_status SET group_key = status_key WHERE group_key IS NULL;
ALTER TABLE lead_status ALTER COLUMN group_key SET NOT NULL;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_lead_status_parent') THEN
        ALTER TABLE lead_status
            ADD CONSTRAINT fk_lead_status_parent FOREIGN KEY (parent_id) REFERENCES lead_status(id);
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_lead_status_parent ON lead_status(institute_id, parent_id);
CREATE INDEX IF NOT EXISTS idx_lead_status_group ON lead_status(institute_id, group_key);

-- group_key is filled by the application. This trigger fills it for a writer that does not know
-- the column (the previous app version after a rollback, or a manual insert), which would
-- otherwise fail on NOT NULL and block seeding statuses for a new institute.
CREATE OR REPLACE FUNCTION lead_status_default_group_key() RETURNS trigger AS $$
BEGIN
    IF NEW.group_key IS NULL THEN
        NEW.group_key := NEW.status_key;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_lead_status_group_key ON lead_status;
CREATE TRIGGER trg_lead_status_group_key
    BEFORE INSERT ON lead_status
    FOR EACH ROW EXECUTE FUNCTION lead_status_default_group_key();
