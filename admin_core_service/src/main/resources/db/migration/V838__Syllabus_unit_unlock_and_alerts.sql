-- Syllabus tracking phase 3. New tables only; everything stays behind SYLLABUS_TRACKING_SETTING.

-- The first time a batch completes a unit (every portion taught). Material unlocked by
-- "When the batch completes a unit" stays open from then on, even if a portion is unmarked later.
CREATE TABLE IF NOT EXISTS batch_unit_unlock (
    id                 VARCHAR(255) PRIMARY KEY,
    institute_id       VARCHAR(255) NOT NULL,
    package_session_id VARCHAR(255) NOT NULL,
    unit_id            VARCHAR(255) NOT NULL REFERENCES syllabus_unit (id),
    unlocked_at        TIMESTAMP    NOT NULL DEFAULT now(),
    CONSTRAINT ux_batch_unit_unlock UNIQUE (package_session_id, unit_id)
);

-- One row per alert sent: a unit past its planned end and not complete. TEACHER first, ADMIN
-- after admin_alert_after_days. Each is sent once per batch and unit.
CREATE TABLE IF NOT EXISTS syllabus_unit_alert (
    id                 VARCHAR(255) PRIMARY KEY,
    institute_id       VARCHAR(255) NOT NULL,
    package_session_id VARCHAR(255) NOT NULL,
    unit_id            VARCHAR(255) NOT NULL REFERENCES syllabus_unit (id),
    audience           VARCHAR(16)  NOT NULL, -- TEACHER | ADMIN
    planned_end        DATE         NOT NULL,
    alerted_at         TIMESTAMP    NOT NULL DEFAULT now(),
    CONSTRAINT ux_syllabus_unit_alert UNIQUE (package_session_id, unit_id, audience)
);
CREATE INDEX IF NOT EXISTS ix_syllabus_unit_alert_institute ON syllabus_unit_alert (institute_id);
