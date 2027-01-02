-- Content Library materials: videos, PDFs and interactive pages next to the questions.
--
-- They hang on the same topic tree as the questions (question_library_node), belong to the
-- same owner institute, and follow the same per-institute hiding. A material is a pointer to
-- an openly licensed item plus the credit its licence asks for.
--
-- The file itself is copied to our storage only when somebody first adds the item to a
-- course. file_id is reserved before the copy starts, so a slide can be made straight away.
-- Every institute that adds the item then uses that one stored file.

CREATE TABLE IF NOT EXISTS content_library_material (
    id              VARCHAR(255) PRIMARY KEY,
    institute_id    VARCHAR(255) NOT NULL,
    kind            VARCHAR(32)  NOT NULL,            -- VIDEO, PDF, INTERACTIVE
    delivery        VARCHAR(32)  NOT NULL,            -- FILE (copied on first add), YOUTUBE, LINK
    title           VARCHAR(500) NOT NULL,
    description     TEXT NULL,
    language        VARCHAR(64)  NULL,
    source          VARCHAR(64)  NOT NULL,
    source_ref      VARCHAR(255) NOT NULL,
    source_page_url TEXT NULL,
    content_url     TEXT NOT NULL,
    thumbnail_url   TEXT NULL,
    size_bytes      BIGINT NULL,
    licence         VARCHAR(64)  NOT NULL,
    credit          TEXT NOT NULL,
    popularity      BIGINT NOT NULL DEFAULT 0,
    status          VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',  -- ACTIVE, REVIEW (only the owner institute sees it), DELETED
    file_id         VARCHAR(255) NULL,
    copy_status     VARCHAR(32)  NOT NULL DEFAULT 'NONE',  -- NONE, PENDING, COPYING, READY, FAILED
    copy_attempts   INTEGER NOT NULL DEFAULT 0,
    copy_started_at TIMESTAMP NULL,
    copy_error      TEXT NULL,
    created_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_content_library_material_source UNIQUE (institute_id, source, source_ref)
);

CREATE INDEX IF NOT EXISTS idx_content_library_material_copy
    ON content_library_material (copy_status) WHERE copy_status IN ('PENDING', 'COPYING');

CREATE TABLE IF NOT EXISTS content_library_material_node (
    node_id       VARCHAR(255) NOT NULL REFERENCES question_library_node (id) ON DELETE CASCADE,
    material_id   VARCHAR(255) NOT NULL REFERENCES content_library_material (id) ON DELETE CASCADE,
    display_order INTEGER NOT NULL DEFAULT 0,
    CONSTRAINT pk_content_library_material_node PRIMARY KEY (node_id, material_id)
);

CREATE INDEX IF NOT EXISTS idx_content_library_material_node_material
    ON content_library_material_node (material_id);

-- What an institute teaches: the topics it picked (a board, a class, an exam) and languages.
-- The library opens on these. No row means it has not chosen yet and sees everything.
CREATE TABLE IF NOT EXISTS content_library_interest (
    institute_id VARCHAR(255) PRIMARY KEY,
    node_ids     TEXT NOT NULL DEFAULT '',
    languages    TEXT NOT NULL DEFAULT '',
    updated_by   VARCHAR(255) NULL,
    updated_at   TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
