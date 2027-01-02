-- Per-quiz opt-in: show the course quiz translation next to each question
-- (original and translation side by side). Off for every existing quiz, so a
-- graded quiz never shows a translation unless its author turns this on.
-- quiz_slide is read by every slide list: fail fast (and let the old pods keep serving)
-- rather than queue those reads behind this ALTER if a long query holds the table.
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '5min';
ALTER TABLE quiz_slide
    ADD COLUMN IF NOT EXISTS show_translation BOOLEAN NOT NULL DEFAULT FALSE;
