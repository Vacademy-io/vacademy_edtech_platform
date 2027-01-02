-- Settings -> Push notifications, one row per institute. No row: every push goes out as before.
CREATE TABLE IF NOT EXISTS push_institute_settings (
    institute_id  VARCHAR(255) PRIMARY KEY,
    enabled       BOOLEAN      NOT NULL DEFAULT TRUE,
    quiet_enabled BOOLEAN      NOT NULL DEFAULT TRUE,
    quiet_start   VARCHAR(5)   NOT NULL DEFAULT '21:00',
    quiet_end     VARCHAR(5)   NOT NULL DEFAULT '08:00',
    timezone      VARCHAR(64)  NOT NULL DEFAULT 'Asia/Kolkata',
    switches      TEXT         NOT NULL DEFAULT '{}',
    updated_by    VARCHAR(255),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Pushes waiting for quiet hours to end or for more of the same kind. Deleted when sent.
CREATE TABLE IF NOT EXISTS push_held (
    id           VARCHAR(255) PRIMARY KEY,
    institute_id VARCHAR(255) NOT NULL,
    user_id      VARCHAR(255) NOT NULL,
    use_case     VARCHAR(64)  NOT NULL,
    title        TEXT,
    body         TEXT,
    data         TEXT,
    send_after   TIMESTAMPTZ  NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_push_held_send_after ON push_held (send_after);
