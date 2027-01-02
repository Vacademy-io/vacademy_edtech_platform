-- Teaching time entered by an admin, for a class the platform could not measure (a YouTube class, a
-- class opened by someone else) or measured wrongly. Append-only: the newest row for a teacher and
-- date counts, and one with no minutes takes the correction back.
CREATE TABLE IF NOT EXISTS class_teaching_correction (
    id           VARCHAR(255) PRIMARY KEY,
    institute_id VARCHAR(255) NOT NULL,
    schedule_id  VARCHAR(255) NOT NULL,
    user_id      VARCHAR(255) NOT NULL,
    minutes      INTEGER,
    reason       VARCHAR(500) NOT NULL,
    created_by   VARCHAR(255) NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_class_teaching_correction_schedule
    ON class_teaching_correction (schedule_id, user_id, created_at DESC);
