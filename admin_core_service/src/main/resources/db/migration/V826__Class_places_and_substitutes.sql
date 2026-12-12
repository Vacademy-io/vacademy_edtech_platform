-- Classes held in a room, or both in a room and online. Everything is optional: a NULL
-- delivery_mode means ONLINE, which is every class created before this.

-- IN_PERSON, ONLINE, BOTH. On live_session: the whole series. On session_schedules: one date only,
-- NULL meaning "as the series".
ALTER TABLE live_session      ADD COLUMN IF NOT EXISTS delivery_mode VARCHAR(16);
ALTER TABLE live_session      ADD COLUMN IF NOT EXISTS venue_id      VARCHAR(255);
ALTER TABLE session_schedules ADD COLUMN IF NOT EXISTS delivery_mode VARCHAR(16);
ALTER TABLE session_schedules ADD COLUMN IF NOT EXISTS venue_id      VARCHAR(255);

CREATE TABLE IF NOT EXISTS class_venue (
    id           VARCHAR(255) PRIMARY KEY,
    institute_id VARCHAR(255) NOT NULL,
    -- the branch it is in; NULL for the main institute
    sub_org_id   VARCHAR(255),
    name         VARCHAR(255) NOT NULL,
    building     VARCHAR(255),
    floor        VARCHAR(64),
    capacity     INTEGER,
    latitude     DOUBLE PRECISION,
    longitude    DOUBLE PRECISION,
    radius_m     INTEGER,
    -- auth_service classroom_room.id, when this room also has a classroom panel
    classroom_room_id VARCHAR(255),
    -- ACTIVE, DELETED
    status       VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
    created_by   VARCHAR(255),
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_class_venue_institute ON class_venue (institute_id, status);

-- Who takes one date of a class. Rows here replace the series' teachers for that date; no rows means
-- the series' teachers take it. No foreign key: editing a series can delete its future dates.
CREATE TABLE IF NOT EXISTS session_schedule_instructors (
    schedule_id      VARCHAR(255) NOT NULL,
    user_id          VARCHAR(255) NOT NULL,
    -- the regular teacher being covered, when it is exactly one
    replaces_user_id VARCHAR(255),
    reason           VARCHAR(500),
    created_by       VARCHAR(255),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    PRIMARY KEY (schedule_id, user_id)
);
CREATE INDEX IF NOT EXISTS idx_session_schedule_instructors_user ON session_schedule_instructors (user_id);

-- Late is PRESENT + late_minutes and On leave is ABSENT + absence_reason, so every report that
-- counts status = 'PRESENT' keeps working.
ALTER TABLE live_session_logs ADD COLUMN IF NOT EXISTS late_minutes      INTEGER;
ALTER TABLE live_session_logs ADD COLUMN IF NOT EXISTS absence_reason    VARCHAR(32);
ALTER TABLE live_session_logs ADD COLUMN IF NOT EXISTS marked_by_user_id VARCHAR(255);
-- ROLL_CALL: taken for a class held only in a room, so an online join does not overwrite it. MANUAL: a
-- roll call of a class people can also join online, which a later join still overwrites as before.
ALTER TABLE live_session_logs ADD COLUMN IF NOT EXISTS mark_source       VARCHAR(16);

-- Saved although the institute blocks clashes: who allowed it and why.
CREATE TABLE IF NOT EXISTS class_clash_override (
    id           VARCHAR(255) PRIMARY KEY,
    institute_id VARCHAR(255) NOT NULL,
    session_id   VARCHAR(255),
    schedule_id  VARCHAR(255),
    user_id      VARCHAR(255) NOT NULL,
    reason       VARCHAR(500) NOT NULL,
    clashes      TEXT         NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_class_clash_override_institute ON class_clash_override (institute_id, created_at);
