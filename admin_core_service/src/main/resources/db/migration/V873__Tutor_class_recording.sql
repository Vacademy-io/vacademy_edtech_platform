-- Group AI class: the recording of a class, played back in the class screen itself.
-- It is not a video file. It is what the class was made of:
--   tutor_class_timeline   every event the class sent to all screens (board, captions, questions,
--                          results), in parts, saved while the class goes on
--   tutor_class_recording  the sound of the people who spoke to the class, and their camera and
--                          shared screen: one row per file
-- The AI teacher's own voice is not here: her lines are kept once, in tutor_tts_cache.
-- Model: ai_service/app/models/tutor_class.py.

CREATE TABLE IF NOT EXISTS tutor_class_timeline (
    id           VARCHAR(255) PRIMARY KEY,
    class_id     VARCHAR(255) NOT NULL REFERENCES tutor_class (id) ON DELETE CASCADE,
    from_ms      BIGINT       NOT NULL,                          -- server time of the first event in it
    to_ms        BIGINT       NOT NULL,
    events_json  JSONB        NOT NULL,
    created_at   TIMESTAMP    NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_tutor_class_timeline_class ON tutor_class_timeline (class_id, from_ms);

CREATE TABLE IF NOT EXISTS tutor_class_recording (
    id           VARCHAR(255) PRIMARY KEY,
    class_id     VARCHAR(255) NOT NULL REFERENCES tutor_class (id) ON DELETE CASCADE,
    kind         VARCHAR(20)  NOT NULL,                          -- speaker_voice | guest_voice | camera | screen
    status       VARCHAR(20)  NOT NULL DEFAULT 'READY',          -- RECORDING | READY | FAILED
    from_ms      BIGINT       NOT NULL,                          -- server time of its first moment
    to_ms        BIGINT,
    file_key     VARCHAR(400) NOT NULL,
    mime         VARCHAR(60)  NOT NULL,
    bytes        BIGINT,
    -- The recording server's own id of the job that makes the file (camera and screen only).
    source_id    VARCHAR(120),
    created_at   TIMESTAMP    NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_tutor_class_recording_class ON tutor_class_recording (class_id, from_ms);
