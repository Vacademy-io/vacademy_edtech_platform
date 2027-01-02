-- Encrypted copies of lesson videos (lesson_video package): one row per file, with the key its
-- pieces are locked with. Deleting a row makes the service prepare that video again when watched.
CREATE TABLE IF NOT EXISTS lesson_video_stream (
    file_id    VARCHAR(255) PRIMARY KEY,
    status     VARCHAR(32)  NOT NULL,
    folder     VARCHAR(255),
    content_key VARCHAR(64),
    playlist   TEXT,
    attempts   INTEGER      NOT NULL DEFAULT 0,
    updated_at TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
