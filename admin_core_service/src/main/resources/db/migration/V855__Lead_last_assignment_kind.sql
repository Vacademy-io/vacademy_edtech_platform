-- V855: lead lists also go by the time an admin FIRST gives a lead to a counsellor.
--
-- V853 stamped last_reassigned_at only when a lead moved from one counsellor to a different one.
-- A lead uploaded unassigned and given to a counsellor later still sat at its entry date, deep in
-- the counsellor's list. From now on an admin assignment with no counsellor before (single edit,
-- leads-list bulk assign, call dashboard) stamps last_reassigned_at too, so the lead goes to the
-- top once and then moves down as new leads arrive. Removal, the same counsellor again and
-- automatic intake assignment (import owner, pool pick, dedup, AI call) still do not stamp.
--
-- last_assignment_kind says which of the two the stamp was, so the list can read
-- "Assigned <time>" or "Reassigned <time>":
--   ASSIGNED   = first counsellor given by an admin
--   REASSIGNED = moved from one counsellor to a different one
--   NULL       = no stamp, or a stamp written before V855 (all of those were reassignments)
--
-- Nullable column with no default, so this is a catalogue-only change. Same lock pattern as V853:
-- if the lock is not free in 5 s the migration fails cleanly and the next deploy retries.
SET LOCAL lock_timeout = '5s';

ALTER TABLE audience_response ADD COLUMN IF NOT EXISTS last_assignment_kind VARCHAR(16);
