-- Whether the learners' parents get this assessment's result when it is released (the
-- "When assessment reports are generated" box under Notify Parents in Add Participants).
--
-- NULL = never chosen. Every assessment made before this column is NULL, and so is one made
-- by a flow that does not show the box (offline test, Evalezy, course slide). NULL follows the
-- institute: parents get the result when its Parents switch is on and a parent template is
-- chosen, which is what happened before. Only FALSE stops it for this assessment.
--
-- A new column, not parent_when_assessment_report_generated: that one was never read, and most
-- rows hold false without anyone having chosen it.

ALTER TABLE assessment_notification_metadata
    ADD COLUMN IF NOT EXISTS parent_report_on_release BOOLEAN NULL;
