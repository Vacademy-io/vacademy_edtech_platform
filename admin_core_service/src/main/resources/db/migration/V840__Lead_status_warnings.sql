-- Per-status confirmation: when on, the CRM asks the user to confirm before a lead is moved
-- INTO or OUT OF this status. The server never blocks the change.
ALTER TABLE lead_status ADD COLUMN IF NOT EXISTS warn_on_change BOOLEAN NOT NULL DEFAULT FALSE;
