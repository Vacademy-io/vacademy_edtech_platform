-- Syllabus phase 4: optional lesson notes on a planned unit, per batch, with approval.
-- One note per batch and unit. Status DRAFT -> SUBMITTED -> APPROVED or CHANGES_REQUESTED
-- (edited back to DRAFT/SUBMITTED). With approval off a saved note is APPROVED straight away.
CREATE TABLE IF NOT EXISTS syllabus_lesson_note (
    id                  VARCHAR(255) PRIMARY KEY,
    institute_id        VARCHAR(255) NOT NULL,
    package_session_id  VARCHAR(255) NOT NULL,
    unit_id             VARCHAR(255) NOT NULL REFERENCES syllabus_unit (id) ON DELETE CASCADE,
    body                TEXT         NOT NULL,
    status              VARCHAR(32)  NOT NULL DEFAULT 'DRAFT',
    author_user_id      VARCHAR(255),
    author_name         VARCHAR(255),
    submitted_at        TIMESTAMP,
    reviewer_user_id    VARCHAR(255),
    reviewer_name       VARCHAR(255),
    reviewed_at         TIMESTAMP,
    review_comment      TEXT,
    created_at          TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at          TIMESTAMP    NOT NULL DEFAULT now(),
    CONSTRAINT uq_syllabus_lesson_note UNIQUE (package_session_id, unit_id),
    CONSTRAINT ck_syllabus_lesson_note_status CHECK (status IN ('DRAFT', 'SUBMITTED', 'APPROVED', 'CHANGES_REQUESTED'))
);
CREATE INDEX IF NOT EXISTS ix_syllabus_lesson_note_review ON syllabus_lesson_note (institute_id, status);
