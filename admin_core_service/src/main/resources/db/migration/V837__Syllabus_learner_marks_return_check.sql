-- Syllabus tracking phase 2: per-student coverage marks and the return check after a temporary break.
-- New tables only; nothing existing is changed. Everything stays behind SYLLABUS_TRACKING_SETTING.

-- A staff member's mark for one student and one portion. In FROM_ATTENDANCE mode only the exceptions
-- are stored (coverage from attendance is calculated); in TEACHER_MARKS mode a DONE row is the coverage.
CREATE TABLE IF NOT EXISTS learner_portion_mark (
    id                  VARCHAR(255) PRIMARY KEY,
    institute_id        VARCHAR(255) NOT NULL,
    user_id             VARCHAR(255) NOT NULL,
    package_session_id  VARCHAR(255) NOT NULL,
    portion_id          VARCHAR(255) NOT NULL REFERENCES syllabus_portion (id),
    state               VARCHAR(16)  NOT NULL,              -- DONE | NOT_DONE
    source              VARCHAR(16)  NOT NULL,              -- AFTER_CLASS | CATCH_UP | GRID | IMPORT
    session_schedule_id VARCHAR(255),
    marked_on           DATE         NOT NULL,
    marked_by_user_id   VARCHAR(255),
    marked_by_name      VARCHAR(255),
    created_at          TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at          TIMESTAMP    NOT NULL DEFAULT now(),
    CONSTRAINT ck_learner_portion_mark_state CHECK (state IN ('DONE', 'NOT_DONE')),
    CONSTRAINT ux_learner_portion_mark UNIQUE (user_id, package_session_id, portion_id)
);
CREATE INDEX IF NOT EXISTS ix_learner_portion_mark_batch ON learner_portion_mark (package_session_id);

-- Opened when a student returns from a temporary break; the teacher records Ready or Needs support.
CREATE TABLE IF NOT EXISTS syllabus_return_check (
    id                  VARCHAR(255) PRIMARY KEY,
    institute_id        VARCHAR(255) NOT NULL,
    user_id             VARCHAR(255) NOT NULL,
    package_session_id  VARCHAR(255) NOT NULL,
    opened_on           DATE         NOT NULL,
    outcome             VARCHAR(16),                         -- NULL while open | READY | NEEDS_SUPPORT
    note                TEXT,
    recorded_by_user_id VARCHAR(255),
    recorded_by_name    VARCHAR(255),
    recorded_at         TIMESTAMP,
    created_at          TIMESTAMP    NOT NULL DEFAULT now(),
    CONSTRAINT ck_syllabus_return_check_outcome CHECK (outcome IS NULL OR outcome IN ('READY', 'NEEDS_SUPPORT'))
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_syllabus_return_check_open
    ON syllabus_return_check (user_id, package_session_id) WHERE outcome IS NULL;
CREATE INDEX IF NOT EXISTS ix_syllabus_return_check_batch ON syllabus_return_check (package_session_id);
