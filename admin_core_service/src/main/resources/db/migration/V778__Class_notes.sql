-- Class notes: what one batch (package session) did with one lecture when a
-- teacher taught it in class. The same lecture shared by many batches gets one
-- record per batch, so each class keeps its own ink, position and log.
-- Additive only: nothing reads these tables until a teacher presses Teach.
CREATE TABLE IF NOT EXISTS class_record (
    id                    VARCHAR(36)  PRIMARY KEY,
    institute_id          VARCHAR(255) NOT NULL,
    package_session_id    VARCHAR(255) NOT NULL,
    slide_id              VARCHAR(255) NOT NULL,
    chapter_id            VARCHAR(255),
    sub_org_id            VARCHAR(255),
    position_index        INTEGER      NOT NULL DEFAULT 0,
    position_slide        INTEGER      NOT NULL DEFAULT 0,
    total_slides          INTEGER,
    max_slide_reached     INTEGER      NOT NULL DEFAULT 0,
    shared_with_learners  BOOLEAN      NOT NULL DEFAULT FALSE,
    last_teacher_user_id  VARCHAR(255),
    last_taught_at        TIMESTAMPTZ,
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_class_record_batch_slide UNIQUE (package_session_id, slide_id)
);

CREATE INDEX IF NOT EXISTS idx_class_record_institute_batch
    ON class_record (institute_id, package_session_id);

-- The pen strokes on one deck slide (page_key = 0-based deck slide index).
CREATE TABLE IF NOT EXISTS class_record_ink (
    id            VARCHAR(36)  PRIMARY KEY,
    record_id     VARCHAR(36)  NOT NULL,
    page_key      INTEGER      NOT NULL,
    strokes_json  TEXT         NOT NULL,
    updated_by    VARCHAR(255),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_class_record_ink_record_page UNIQUE (record_id, page_key)
);

-- One sitting = one press of Teach: who taught, when, and which slides were covered.
CREATE TABLE IF NOT EXISTS class_record_sitting (
    id               VARCHAR(36)  PRIMARY KEY,
    record_id        VARCHAR(36)  NOT NULL,
    teacher_user_id  VARCHAR(255) NOT NULL,
    started_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    ended_at         TIMESTAMPTZ,
    from_slide       INTEGER      NOT NULL DEFAULT 0,
    to_slide         INTEGER      NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_class_record_sitting_record
    ON class_record_sitting (record_id);
