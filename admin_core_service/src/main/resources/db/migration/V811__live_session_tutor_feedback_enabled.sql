-- V811: per-class switch for the tutor's post-class feedback prompt.
--
-- TRUE  = once a scheduled occurrence of this class has ended, each instructor is
--         asked to write feedback for the learners (saved as a LIVE_CLASS_FEEDBACK
--         remark on the learner, optionally visible to the learner and parent).
-- FALSE / NULL = no prompt. NULL on every existing row, so nothing changes for
-- classes created before this column existed.
ALTER TABLE live_session ADD COLUMN IF NOT EXISTS tutor_feedback_enabled BOOLEAN NULL;
