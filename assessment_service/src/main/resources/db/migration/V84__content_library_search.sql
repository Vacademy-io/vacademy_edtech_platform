-- One search over everything in the Content Library: videos, PDFs, interactive pages and questions.
--
-- One row per place an item sits in, because the names of the topics above it ("NCERT",
-- "Class 10", "Electricity") are searched together with its own title and text. The rows are
-- derived data: ContentLibrarySearchIndexer fills and refreshes them in the background, so the
-- table may be emptied at any time.
--
-- words is built by the service, not by to_tsvector: the default parser breaks Indian scripts
-- at vowel signs. Weights: A own title, B the topic, C the topics above, D everything else.

CREATE TABLE IF NOT EXISTS content_library_search (
    node_id      VARCHAR(255) NOT NULL,
    item_id      VARCHAR(255) NOT NULL,
    kind         VARCHAR(32)  NOT NULL,            -- VIDEO, PDF, INTERACTIVE, QUESTION
    language     VARCHAR(64)  NULL,
    same_key     VARCHAR(255) NOT NULL,            -- equal for the same file imported for two places
    title_words  INTEGER      NOT NULL DEFAULT 0,
    for_teachers BOOLEAN      NOT NULL DEFAULT FALSE,
    popularity   BIGINT       NOT NULL DEFAULT 0,
    words        TSVECTOR     NOT NULL,
    stamp        VARCHAR(32)  NOT NULL,            -- changes when the item or a topic name changes
    CONSTRAINT pk_content_library_search PRIMARY KEY (node_id, item_id)
);

CREATE INDEX IF NOT EXISTS idx_content_library_search_words ON content_library_search USING gin (words);
CREATE INDEX IF NOT EXISTS idx_content_library_search_item ON content_library_search (item_id);

-- Every word of the library and how many rows hold it, to correct spelling.
CREATE TABLE IF NOT EXISTS content_library_search_word (
    word VARCHAR(64) PRIMARY KEY,
    uses INTEGER NOT NULL
);

-- Single row. The server that moves due_at forward does the refresh; the others skip it.
CREATE TABLE IF NOT EXISTS content_library_search_state (
    id       INTEGER PRIMARY KEY,
    due_at   TIMESTAMP NOT NULL,
    asked_at TIMESTAMP NULL
);
INSERT INTO content_library_search_state (id, due_at) VALUES (1, CURRENT_TIMESTAMP) ON CONFLICT (id) DO NOTHING;

-- What people look for, above all what they do not find. No user is stored.
CREATE TABLE IF NOT EXISTS content_library_search_log (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    institute_id VARCHAR(255) NOT NULL,
    query        VARCHAR(200) NOT NULL,
    results      INTEGER      NOT NULL,
    created_at   TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
