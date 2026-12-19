-- A survey section can be the registration form (who the person is) instead of a page of
-- questions. NULL = an ordinary section.
ALTER TABLE survey_section ADD COLUMN IF NOT EXISTS kind VARCHAR(16);
