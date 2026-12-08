-- ================================================================================
-- V798: Remember the start time an admin chose for a bulk AI-call campaign.
--
-- A scheduled campaign stamps that time on each queued call as not_before, but
-- not_before is a moving gate: a lane hold (calling hours, daily cap) pushes it
-- later and a dial clears the item's reason, so after the first hold the chosen
-- time is gone. The Call Queue tab shows it on the Campaign runs card, so it is
-- kept in its own column, written once at enqueue and never moved.
--
-- Backfill: calls still waiting under the scheduled reason carry the chosen time
-- in not_before untouched (a hold rewrites the reason too), so campaigns that are
-- scheduled right now show their time from the first deploy. Runs that already
-- dialled cannot be recovered and simply show no scheduled time.
-- ================================================================================

ALTER TABLE ai_call_queue ADD COLUMN IF NOT EXISTS scheduled_start_at TIMESTAMP;

UPDATE ai_call_queue
   SET scheduled_start_at = not_before
 WHERE scheduled_start_at IS NULL
   AND status = 'QUEUED'
   AND not_before IS NOT NULL
   AND status_reason = 'Scheduled for the time chosen when the campaign was started.';
