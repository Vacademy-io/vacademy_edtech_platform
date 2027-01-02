-- Which lesson files were moved behind signed, expiring links (LessonFileProtectionJob), so each
-- file is handled once. Deleting a row makes the job look at that file again.
CREATE TABLE IF NOT EXISTS lesson_file_protection (
    file_id    VARCHAR(255) PRIMARY KEY,
    status     VARCHAR(32)  NOT NULL,
    attempts   INTEGER      NOT NULL DEFAULT 1,
    created_at TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
