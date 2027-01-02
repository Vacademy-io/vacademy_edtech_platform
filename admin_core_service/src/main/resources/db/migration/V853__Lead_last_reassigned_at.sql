-- V853: when a lead was last handed from one counsellor to another, kept on the lead itself.
--
-- Lead lists sort newest first on submitted_at, so a lead reassigned today stayed where its
-- old entry date put it (page 7 stayed page 7) and the new counsellor could not find it. A
-- 30-day window also hid it once it was older than the window.
--
-- last_reassigned_at = the last time an admin moved the lead from one counsellor to a different
-- one (single edit, leads-list bulk assign, workbench reassign, pool backup, call dashboard).
-- First assignment, removal and automatic intake / AI-call assignment do not set it. NULL = never.
-- Recent Leads (request flag reassigned_on_top) sorts on GREATEST(submitted_at, last_reassigned_at),
-- so a reassigned lead goes to the top once and then moves down as new leads arrive, and its date
-- window also counts a reassignment inside it. Every other caller (reports, dashboard counts, other
-- lists) does not send the flag and keeps submitted_at. No backfill: earlier reassignments keep their place.
--
-- audience_response is the busiest CRM table. Same lock pattern as V676: if the lock is not
-- free in 5 s the migration fails cleanly, the old pods keep serving and the next deploy
-- retries. To skip the lock entirely, ADD COLUMN + CREATE INDEX CONCURRENTLY can be run by
-- hand first; the IF NOT EXISTS clauses then make them no-ops here.
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '5min';

ALTER TABLE audience_response ADD COLUMN IF NOT EXISTS last_reassigned_at TIMESTAMP;

-- Lets Recent Leads walk the new sort order and stop after one page, as the
-- submitted_at index did for the default sort.
CREATE INDEX IF NOT EXISTS idx_audience_response_recent_order
    ON audience_response ((GREATEST(submitted_at, last_reassigned_at)));

-- Same for one campaign (was idx_audience_response_audience_submitted).
CREATE INDEX IF NOT EXISTS idx_audience_response_audience_recent_order
    ON audience_response (audience_id, (GREATEST(submitted_at, last_reassigned_at)) DESC);

-- The date filter's "reassigned inside the window" arm, ORed with the submitted_at range.
-- Only reassigned leads, so it stays tiny.
CREATE INDEX IF NOT EXISTS idx_audience_response_last_reassigned_at
    ON audience_response (audience_id, last_reassigned_at)
    WHERE last_reassigned_at IS NOT NULL;
