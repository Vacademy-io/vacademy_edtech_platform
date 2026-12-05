-- Files an outbound email carried, kept against its notification_log row so the student timeline's
-- Resend can send the same email again with its attachments. Only emails with attachments write rows,
-- and an email whose files add up to more than 10 MB keeps none (the resend then goes without them).
CREATE TABLE IF NOT EXISTS notification_log_attachment (
    id                   VARCHAR(255) PRIMARY KEY,
    notification_log_id  VARCHAR(255) NOT NULL REFERENCES notification_log (id) ON DELETE CASCADE,
    filename             TEXT         NOT NULL,
    content              BYTEA        NOT NULL,
    size_bytes           BIGINT       NOT NULL,
    created_at           TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_notification_log_attachment_log_id
    ON notification_log_attachment (notification_log_id);
