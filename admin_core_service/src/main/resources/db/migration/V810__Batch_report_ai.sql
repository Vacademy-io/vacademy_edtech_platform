-- AI analysis of a batch report (Learning Reports, Batch, Generate report). One row per run.
-- scope_key is a hash of the batches, dates and assessments the report covers, so the preview,
-- the PDF and the emails of the same report reuse one paid run. group_key leaves out the dates,
-- to find the latest run of the same batches and assessments for another period.
CREATE TABLE IF NOT EXISTS batch_report_ai (
    id             VARCHAR(36)  PRIMARY KEY,
    institute_id   VARCHAR(255) NOT NULL,
    scope_key      VARCHAR(64)  NOT NULL,
    group_key      VARCHAR(64)  NOT NULL,
    start_date     DATE         NOT NULL,
    end_date       DATE         NOT NULL,
    status         VARCHAR(20)  NOT NULL,
    content_json   TEXT,
    error_message  TEXT,
    created_by     VARCHAR(255),
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_batch_report_ai_scope
    ON batch_report_ai (institute_id, scope_key, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_batch_report_ai_group
    ON batch_report_ai (institute_id, group_key, created_at DESC);
