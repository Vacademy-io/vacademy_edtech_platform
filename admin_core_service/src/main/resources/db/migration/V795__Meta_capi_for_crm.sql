-- Meta Conversions API for CRM (Conversion Leads).
-- Design: docs/capi/META_CONVERSIONS_API_FOR_CRM.md
-- All column adds are nullable or have a constant default, so they are metadata-only
-- on Postgres 11+ and do not rewrite or lock the tables for long. No new index on the
-- big existing tables: the sender reads audience_response by created_at and
-- lead_status_history by (audience_response_id, changed_at), both already indexed.

-- Meta leadgen_id of the Instant Form submission that created this lead. Set only for
-- META_LEAD_ADS leads created after this migration. Older leads stay null and are
-- matched on hashed email / phone instead.
ALTER TABLE audience_response ADD COLUMN IF NOT EXISTS platform_lead_id VARCHAR(32);

-- One setup per institute: the dataset id and token pasted from Events Manager cover
-- every Meta lead form of the institute, including forms connected later. A dataset
-- belongs to the Business, not to a form, so the admin sets it up once.
CREATE TABLE IF NOT EXISTS meta_capi_config (
    id                VARCHAR(255) PRIMARY KEY,
    institute_id      VARCHAR(255) NOT NULL,
    enabled           BOOLEAN      NOT NULL DEFAULT FALSE,
    dataset_id        VARCHAR(64),
    access_token_enc  TEXT,
    stage_config_json TEXT,
    status            VARCHAR(30),
    status_detail     TEXT,
    enabled_at        TIMESTAMP,
    last_sent_at      TIMESTAMP,
    created_at        TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at        TIMESTAMP    NOT NULL DEFAULT now(),
    CONSTRAINT uq_meta_capi_config_institute UNIQUE (institute_id)
);

-- Per form opt-out. Default false, so every form, new ones too, is covered by the
-- institute setup unless the admin unticks it.
ALTER TABLE form_webhook_connector
    ADD COLUMN IF NOT EXISTS capi_excluded BOOLEAN NOT NULL DEFAULT FALSE;

-- One row per (lead, stage) sent or attempted. The unique key makes each stage go to
-- Meta once per lead, even when the lead moves back and forth between statuses.
-- connector_id names the form the lead came from, for the activity list.
CREATE TABLE IF NOT EXISTS meta_capi_event_log (
    id                     VARCHAR(255) PRIMARY KEY,
    institute_id           VARCHAR(255) NOT NULL,
    connector_id           VARCHAR(255) NOT NULL,
    audience_response_id   VARCHAR(255) NOT NULL,
    lead_status_history_id VARCHAR(255),
    event_name             VARCHAR(255) NOT NULL,
    event_time             TIMESTAMP    NOT NULL,
    match_key              VARCHAR(20)  NOT NULL,
    status                 VARCHAR(20)  NOT NULL,
    attempts               INT          NOT NULL DEFAULT 0,
    last_error             TEXT,
    fbtrace_id             VARCHAR(100),
    created_at             TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at             TIMESTAMP    NOT NULL DEFAULT now(),
    sent_at                TIMESTAMP,
    CONSTRAINT uq_meta_capi_event_log_response_event UNIQUE (audience_response_id, event_name)
);

-- Settings dialog: recent rows and 7-day counts for one institute.
CREATE INDEX IF NOT EXISTS idx_meta_capi_event_log_institute_updated
    ON meta_capi_event_log (institute_id, updated_at DESC);
