-- The teacher's marking criteria for the AI check of an assignment slide, as JSON
-- (max_marks plus a list of criteria with marks). NULL lets the AI write its own.
ALTER TABLE assignment_slide ADD COLUMN IF NOT EXISTS ai_criteria_json TEXT;
