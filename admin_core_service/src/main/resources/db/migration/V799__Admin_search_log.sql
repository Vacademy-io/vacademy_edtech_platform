-- Admin global search (top bar / ⌘K) logs one row per search: what was typed,
-- what came back and what was picked, so the team can see what people look for
-- and what search fails to find. Queries can hold names or phone numbers, so
-- rows older than 180 days are deleted (AdminSearchLogController cleanup).
CREATE TABLE IF NOT EXISTS admin_search_log (
    id            VARCHAR(36)  PRIMARY KEY,
    institute_id  VARCHAR(255) NOT NULL,
    user_id       VARCHAR(255),
    query         VARCHAR(200) NOT NULL,
    picked_type   VARCHAR(32),
    picked_label  VARCHAR(200),
    page_hits     INT,
    record_hits   INT,
    page_path     VARCHAR(300),
    created_at    TIMESTAMP    NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_admin_search_log_inst_created
    ON admin_search_log (institute_id, created_at);
