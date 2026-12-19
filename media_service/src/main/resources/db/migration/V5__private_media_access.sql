-- Who may receive a short-lived signed link for a private-bucket object whose key carries
-- no institute id (older uploads such as form file fields, assistant chat images, doubt
-- images). Read by the private-media sign route; rows are loaded by a separate data script.
CREATE TABLE IF NOT EXISTS private_media_access (
    id            VARCHAR(64)  PRIMARY KEY,
    object_key    TEXT         NOT NULL,
    institute_id  VARCHAR(64),
    owner_user_id VARCHAR(64),
    -- STAFF: any non-learner role in institute_id; MEMBERS: any role in institute_id
    audience      VARCHAR(16)  NOT NULL DEFAULT 'STAFF',
    source        VARCHAR(64),
    created_at    TIMESTAMP    NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_private_media_access_key ON private_media_access (object_key);
