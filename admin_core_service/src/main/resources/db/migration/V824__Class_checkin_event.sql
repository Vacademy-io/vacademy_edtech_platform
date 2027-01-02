-- Append-only record of who arrived at or left a class, and when.
--
-- Today it holds staff joins and leaves of online classes: the join click, plus the room times the
-- meeting provider reports after the class. live_session_logs keeps only the latest join per person,
-- so punctuality cannot be read from it. Rows are never updated.
--
-- No foreign key to session_schedules on purpose: editing a weekly class deletes and recreates its
-- future dates, and that must not delete or block this history.
CREATE TABLE IF NOT EXISTS class_checkin_event (
    id                VARCHAR(255) PRIMARY KEY,
    institute_id      VARCHAR(255) NOT NULL,
    user_id           VARCHAR(255) NOT NULL,
    -- STAFF, LEARNER
    person_type       VARCHAR(16)  NOT NULL,
    -- ONLINE_JOIN (pressed start/join in Vacademy), PROVIDER_REPORT (the provider's end-of-class report)
    source            VARCHAR(32)  NOT NULL,
    -- what reported it: BBB, ZOOM, GOOGLE_MEET
    device_id         VARCHAR(255) NOT NULL,
    -- IN, OUT
    direction         VARCHAR(8)   NOT NULL,
    occurred_at       TIMESTAMPTZ  NOT NULL,
    received_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    -- the reporter's own id for the event, so a report sent twice is stored once
    external_event_id VARCHAR(512),
    session_id        VARCHAR(255),
    schedule_id       VARCHAR(255)
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_class_checkin_event_external
    ON class_checkin_event (device_id, external_event_id) WHERE external_event_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_class_checkin_event_schedule
    ON class_checkin_event (schedule_id, user_id);
CREATE INDEX IF NOT EXISTS idx_class_checkin_event_person
    ON class_checkin_event (institute_id, user_id, occurred_at);
