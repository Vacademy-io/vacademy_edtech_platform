-- Open Evaluation API: exam created from a question-paper PDF (POST /v1/exams/from-paper).
--
-- One row per exam whose questions are read from a PDF by ai_service. The read runs in
-- the background on ai_service (task_id). The first GET of the exam after it finishes
-- adds the questions to the draft exam and moves status reading to ready or failed.
-- Exams made any other way have no row here, so their responses do not change.
--
-- Additive only: a new table and indexes, every statement idempotent (IF NOT EXISTS).
-- No upload url or token is stored, only the ids of the uploads that were read.
CREATE TABLE IF NOT EXISTS api_exam_paper_read (
    assessment_id         VARCHAR(255) PRIMARY KEY,
    institute_id          VARCHAR(255) NOT NULL,
    key_id                VARCHAR(36)  NOT NULL,
    task_id               VARCHAR(255) NOT NULL,
    paper_upload_id       VARCHAR(36)  NOT NULL,
    answer_key_upload_id  VARCHAR(36),
    status                VARCHAR(16)  NOT NULL DEFAULT 'reading',
    pages                 INT,
    quoted_credits        NUMERIC(14, 2),
    credits_charged       NUMERIC(14, 2),
    questions_imported    INT          NOT NULL DEFAULT 0,
    warnings              JSONB,
    error_code            VARCHAR(48),
    error_message         TEXT,
    started_at            TIMESTAMP    NOT NULL DEFAULT now(),
    completed_at          TIMESTAMP,
    created_at            TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at            TIMESTAMP    NOT NULL DEFAULT now(),
    CONSTRAINT ck_api_exam_paper_read_status CHECK (status IN ('reading', 'ready', 'failed'))
);

-- A paper upload is read once: a second read of it is refused until the first one failed.
CREATE UNIQUE INDEX IF NOT EXISTS ux_api_exam_paper_read_upload
    ON api_exam_paper_read (paper_upload_id) WHERE status <> 'failed';
CREATE UNIQUE INDEX IF NOT EXISTS ux_api_exam_paper_read_task
    ON api_exam_paper_read (task_id);
