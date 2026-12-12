-- Learner profile: habit moments. The Student AI also notes single moments in a chat
-- that speak for (+1) or against (-1) a learning habit or learning emotion — curiosity,
-- persistence, confidence calibration... (ai_service learner_profile extract.DIMENSIONS).
-- They are learner_profile_signal rows with kind = 'DISPOSITION'; LearnerProfileService
-- turns enough of them into a level per dimension. Staff only, like every signal.

ALTER TABLE learner_profile_signal
    ADD COLUMN IF NOT EXISTS dimension VARCHAR(40),
    ADD COLUMN IF NOT EXISTS polarity  SMALLINT;

CREATE INDEX IF NOT EXISTS idx_learner_profile_signal_habits
    ON learner_profile_signal (institute_id, user_id, dimension)
    WHERE kind = 'DISPOSITION';
