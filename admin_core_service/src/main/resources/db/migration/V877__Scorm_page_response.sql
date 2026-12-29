-- Answers that website visitors give to a SCORM package (a quiz or a survey) shown on a site page
-- through a scormViewer section with saveResponses on. Visitors are not signed in: one row is one
-- page visit, keyed by a random id the page makes, and it holds no user id, name or address unless
-- the package itself asks for one as a question.

CREATE TABLE IF NOT EXISTS scorm_page_response (
    id                VARCHAR(36)  PRIMARY KEY,            -- random id the page makes for each visit
    institute_id      VARCHAR(255) NOT NULL,
    catalogue_id      VARCHAR(255) NOT NULL,               -- the site (course_catalogue) the page is on
    launch_url        TEXT         NOT NULL,               -- the scormViewer package (its player URL)
    completion_status VARCHAR(50),
    success_status    VARCHAR(50),
    score_raw         DOUBLE PRECISION,
    cmi_json          JSONB,
    created_at        TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at        TIMESTAMP    NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS ix_scorm_page_response_package
    ON scorm_page_response (institute_id, launch_url, created_at DESC);
