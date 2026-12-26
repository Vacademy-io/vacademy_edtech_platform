-- Typed answers to an assignment slide's own questions (one word, long answer, numeric, MCQ),
-- kept with the submission as a JSON list. NULL when the learner only uploaded files.
ALTER TABLE assignment_slide_tracked ADD COLUMN IF NOT EXISTS answers_json TEXT;
