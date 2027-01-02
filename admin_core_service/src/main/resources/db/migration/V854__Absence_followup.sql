-- Absence follow-up (ABSENCE_FOLLOWUP_SETTING, off by default): one row per run of missed classes
-- of a learner in a batch. Open while the learner keeps missing; closed when they attend again.
CREATE TABLE IF NOT EXISTS absence_followup (
    id                   VARCHAR(255) PRIMARY KEY,
    institute_id         VARCHAR(255) NOT NULL,
    user_id              VARCHAR(255) NOT NULL,
    package_session_id   VARCHAR(255) NOT NULL,
    first_class          BOOLEAN      NOT NULL DEFAULT FALSE,
    missed_count         INTEGER      NOT NULL DEFAULT 0,
    stage                VARCHAR(16)  NOT NULL,
    missed_dates         TEXT,
    last_missed_schedule_id VARCHAR(255),
    started_on           DATE         NOT NULL,
    status               VARCHAR(16)  NOT NULL DEFAULT 'OPEN',
    closed_reason        VARCHAR(32),
    last_feedback        TEXT,
    last_feedback_at     TIMESTAMP,
    last_feedback_by_name VARCHAR(255),
    feedback_log         TEXT,
    student_messaged_count INTEGER    NOT NULL DEFAULT 0,
    reminded_schedule_id VARCHAR(255),
    alerted_schedule_id  VARCHAR(255),
    risk_flagged_at      TIMESTAMP,
    created_at           TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at           TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    closed_at            TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_absence_followup_open
    ON absence_followup (user_id, package_session_id) WHERE status <> 'CLOSED';
CREATE INDEX IF NOT EXISTS idx_absence_followup_institute_status
    ON absence_followup (institute_id, status);
