-- Lessons an institute shows to visitors before they enrol ("Free preview").
--
-- One row per (course, lesson). The mark is kept per course, not per batch: the
-- batches of a course usually share the same lessons (an Online and an Offline
-- batch, for example), and a lesson reused by a second course stays locked there.
--
-- A lesson with no row here is never served by the open (no-login) endpoints.
CREATE TABLE IF NOT EXISTS course_free_preview (
    id                      VARCHAR(36)  PRIMARY KEY,
    institute_id            VARCHAR(255) NOT NULL,
    package_id              VARCHAR(255) NOT NULL,
    slide_id                VARCHAR(255) NOT NULL,
    -- Minutes of a video, pages of a PDF. NULL: the whole lesson.
    limit_value             INTEGER,
    -- The shortened PDF handed to visitors, and what it was cut from. It is cut
    -- again when the lesson's file or the limit changes.
    preview_file_id         VARCHAR(255),
    preview_source_file_id  VARCHAR(255),
    preview_pages           INTEGER,
    created_by              VARCHAR(255),
    created_at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_course_free_preview_lesson
    ON course_free_preview (package_id, slide_id);
CREATE INDEX IF NOT EXISTS idx_course_free_preview_institute
    ON course_free_preview (institute_id);
