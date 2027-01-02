-- Syllabus tracking, phase 1: syllabus (per course + level), batch plan, what each batch was taught.
-- Off per institute (SYLLABUS_TRACKING_SETTING); nothing reads these tables until it is switched on.

CREATE TABLE IF NOT EXISTS syllabus (
    id                 VARCHAR(255) PRIMARY KEY,
    institute_id       VARCHAR(255) NOT NULL,
    package_id         VARCHAR(255) NOT NULL,
    level_id           VARCHAR(255) NOT NULL,
    name               VARCHAR(255) NOT NULL,
    pacing             VARCHAR(16)  NOT NULL DEFAULT 'WEEKS',          -- WEEKS | CLASSES
    coverage_mode      VARCHAR(32)  NOT NULL DEFAULT 'FROM_ATTENDANCE', -- FROM_ATTENDANCE | TEACHER_MARKS
    label_1            VARCHAR(64)  NOT NULL DEFAULT 'Unit',
    label_2            VARCHAR(64)  NOT NULL DEFAULT 'Chapter',
    label_3            VARCHAR(64)  NOT NULL DEFAULT 'Topic',
    alert_depth        VARCHAR(16)  NOT NULL DEFAULT 'TOP',              -- TOP | ALL
    status             VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',           -- ACTIVE | ARCHIVED
    created_by_user_id VARCHAR(255),
    created_at         TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at         TIMESTAMP    NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_syllabus_active_stage
    ON syllabus (package_id, level_id) WHERE status = 'ACTIVE';
CREATE INDEX IF NOT EXISTS ix_syllabus_institute ON syllabus (institute_id);

CREATE TABLE IF NOT EXISTS syllabus_unit (
    id          VARCHAR(255) PRIMARY KEY,
    syllabus_id VARCHAR(255) NOT NULL REFERENCES syllabus (id),
    parent_id   VARCHAR(255) REFERENCES syllabus_unit (id),
    depth       SMALLINT     NOT NULL,
    seq         INT          NOT NULL,
    title       VARCHAR(500) NOT NULL,
    length      INT,                                   -- lowest units only: weeks or classes
    status      VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE', -- ACTIVE | ARCHIVED
    created_at  TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at  TIMESTAMP    NOT NULL DEFAULT now(),
    CONSTRAINT ck_syllabus_unit_depth CHECK (depth BETWEEN 1 AND 3)
);
CREATE INDEX IF NOT EXISTS ix_syllabus_unit_syllabus ON syllabus_unit (syllabus_id);

CREATE TABLE IF NOT EXISTS syllabus_portion (
    id         VARCHAR(255) PRIMARY KEY,
    unit_id    VARCHAR(255) NOT NULL REFERENCES syllabus_unit (id),
    seq        INT          NOT NULL,
    text       TEXT         NOT NULL,
    status     VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE', -- ACTIVE | ARCHIVED (never deleted once taught)
    created_at TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at TIMESTAMP    NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_syllabus_portion_unit ON syllabus_portion (unit_id);

-- The syllabus laid on one batch's calendar. Dates are calculated on read from these inputs.
CREATE TABLE IF NOT EXISTS batch_plan (
    id                 VARCHAR(255) PRIMARY KEY,
    institute_id       VARCHAR(255) NOT NULL,
    package_session_id VARCHAR(255) NOT NULL,
    syllabus_id        VARCHAR(255) NOT NULL REFERENCES syllabus (id),
    start_date         DATE         NOT NULL,
    end_date           DATE,
    week_offset        INT          NOT NULL DEFAULT 0,
    status             VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE', -- ACTIVE | COMPLETED | ARCHIVED
    created_by_user_id VARCHAR(255),
    created_at         TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at         TIMESTAMP    NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_batch_plan_active
    ON batch_plan (package_session_id) WHERE status = 'ACTIVE';

-- A unit whose start staff fixed (an exam week, a workshop). Later units flow from it.
CREATE TABLE IF NOT EXISTS batch_plan_pin (
    id           VARCHAR(255) PRIMARY KEY,
    plan_id      VARCHAR(255) NOT NULL REFERENCES batch_plan (id),
    unit_id      VARCHAR(255) NOT NULL REFERENCES syllabus_unit (id),
    pinned_start DATE         NOT NULL,
    created_at   TIMESTAMP    NOT NULL DEFAULT now(),
    CONSTRAINT ux_batch_plan_pin UNIQUE (plan_id, unit_id)
);

CREATE TABLE IF NOT EXISTS batch_break (
    id                 VARCHAR(255) PRIMARY KEY,
    institute_id       VARCHAR(255) NOT NULL,
    package_session_id VARCHAR(255) NOT NULL,
    from_date          DATE         NOT NULL,
    to_date            DATE         NOT NULL,
    reason             VARCHAR(255),
    created_by_user_id VARCHAR(255),
    created_at         TIMESTAMP    NOT NULL DEFAULT now(),
    CONSTRAINT ck_batch_break_dates CHECK (to_date >= from_date)
);
CREATE INDEX IF NOT EXISTS ix_batch_break_batch ON batch_break (package_session_id);

-- One row per batch and portion: the batch was taught it.
CREATE TABLE IF NOT EXISTS batch_portion_taught (
    id                  VARCHAR(255) PRIMARY KEY,
    institute_id        VARCHAR(255) NOT NULL,
    package_session_id  VARCHAR(255) NOT NULL,
    plan_id             VARCHAR(255) REFERENCES batch_plan (id),
    portion_id          VARCHAR(255) NOT NULL REFERENCES syllabus_portion (id),
    taught_on           DATE         NOT NULL,
    session_schedule_id VARCHAR(255),
    source              VARCHAR(32)  NOT NULL, -- AFTER_CLASS | SYLLABUS_TAB | IMPORT
    marked_by_user_id   VARCHAR(255),
    marked_by_name      VARCHAR(255),
    created_at          TIMESTAMP    NOT NULL DEFAULT now(),
    CONSTRAINT ux_batch_portion_taught UNIQUE (package_session_id, portion_id)
);
CREATE INDEX IF NOT EXISTS ix_batch_portion_taught_schedule ON batch_portion_taught (session_schedule_id);

-- A class that was marked (even with nothing covered), with an optional note.
CREATE TABLE IF NOT EXISTS class_note (
    id                   VARCHAR(255) PRIMARY KEY,
    institute_id         VARCHAR(255) NOT NULL,
    session_schedule_id  VARCHAR(255) NOT NULL,
    package_session_id   VARCHAR(255) NOT NULL,
    note                 TEXT,
    file_ids             TEXT,
    shared_with_students BOOLEAN      NOT NULL DEFAULT FALSE,
    marked_by_user_id    VARCHAR(255),
    marked_by_name       VARCHAR(255),
    created_at           TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at           TIMESTAMP    NOT NULL DEFAULT now(),
    CONSTRAINT ux_class_note UNIQUE (session_schedule_id, package_session_id)
);
CREATE INDEX IF NOT EXISTS ix_class_note_batch ON class_note (package_session_id);

-- Who unmarked or changed what, since unmarking deletes the taught row.
CREATE TABLE IF NOT EXISTS syllabus_audit (
    id                 VARCHAR(255) PRIMARY KEY,
    institute_id       VARCHAR(255) NOT NULL,
    package_session_id VARCHAR(255),
    action             VARCHAR(64)  NOT NULL,
    detail             TEXT,
    user_id            VARCHAR(255),
    user_name          VARCHAR(255),
    created_at         TIMESTAMP    NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_syllabus_audit_batch ON syllabus_audit (package_session_id, created_at);
