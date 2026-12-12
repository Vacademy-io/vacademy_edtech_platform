-- Timetable planner drafts. The input (batches, subjects, teachers, rooms, periods) and the last
-- result are kept as JSON: a draft is a working document, and publishing creates normal classes.
CREATE TABLE IF NOT EXISTS class_plan (
    id           VARCHAR(255) PRIMARY KEY,
    institute_id VARCHAR(255) NOT NULL,
    name         VARCHAR(255) NOT NULL,
    -- DRAFT, PUBLISHED, DELETED
    status       VARCHAR(16)  NOT NULL DEFAULT 'DRAFT',
    input_json   JSONB        NOT NULL,
    result_json  JSONB,
    -- the classes publishing created
    session_ids  JSONB,
    created_by   VARCHAR(255),
    updated_by   VARCHAR(255),
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    published_at TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS idx_class_plan_institute ON class_plan (institute_id, status, updated_at DESC);
