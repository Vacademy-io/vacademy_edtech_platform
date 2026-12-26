-- Open Evaluation API: the institute's own wording rules for the remarks on a checked copy.
--
-- Optional free text per exam (POST/PATCH /v1/exams `comment_guidelines`). When set it is
-- sent to the copy check and beats the exam board's built-in remark style. Nullable and
-- additive: exams without it behave exactly as before.
ALTER TABLE api_exam ADD COLUMN IF NOT EXISTS comment_guidelines TEXT;
