-- Class board: an infinite canvas a teacher keeps per batch (package session).
-- A batch can have many named boards. Additive only: nothing reads these tables
-- until a teacher opens a board.
CREATE TABLE IF NOT EXISTS class_board (
    id                    VARCHAR(36)  PRIMARY KEY,
    institute_id          VARCHAR(255) NOT NULL,
    package_session_id    VARCHAR(255) NOT NULL,
    sub_org_id            VARCHAR(255),
    name                  VARCHAR(200) NOT NULL,
    status                VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    shared_with_learners  BOOLEAN      NOT NULL DEFAULT FALSE,
    -- Bumped by one on every scene save; a save names the version it started from.
    version               INTEGER      NOT NULL DEFAULT 0,
    created_by            VARCHAR(255),
    updated_by            VARCHAR(255),
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_class_board_institute_batch_status
    ON class_board (institute_id, package_session_id, status);

-- The canvas itself, kept apart so listing boards never loads it. No row until the first save.
CREATE TABLE IF NOT EXISTS class_board_scene (
    board_id    VARCHAR(36)  PRIMARY KEY,
    scene_json  TEXT         NOT NULL,
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
