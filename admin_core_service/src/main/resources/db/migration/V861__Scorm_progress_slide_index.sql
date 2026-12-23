-- The slide Activity Stats list now also reads SCORM learners by slide_id.
-- The existing index starts with user_id, so add one led by slide_id.
CREATE INDEX IF NOT EXISTS idx_scorm_progress_slide_user ON scorm_learner_progress (slide_id, user_id);
