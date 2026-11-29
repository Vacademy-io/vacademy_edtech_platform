-- Return reminders (JOURNEY_STATUS_SETTING.return_reminder, off by default): one row per learner
-- per return date, so the reminder and the staff alert go out once even with several replicas.
-- New table only.
CREATE TABLE IF NOT EXISTS return_reminder_log (
    id VARCHAR(255) PRIMARY KEY,
    institute_id VARCHAR(255) NOT NULL,
    user_id VARCHAR(255) NOT NULL,
    package_session_key VARCHAR(255) NOT NULL DEFAULT '',  -- '' = a break on every batch
    return_date DATE NOT NULL,
    source VARCHAR(40) NOT NULL,                           -- PAUSE, HOLD, STATUS
    learner_result VARCHAR(40),                            -- SENT, NO_WORKFLOW, OFF, FAILED
    staff_alerted BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_return_reminder UNIQUE (institute_id, user_id, package_session_key, return_date)
);
CREATE INDEX IF NOT EXISTS idx_return_reminder_log_institute ON return_reminder_log (institute_id, created_at);
