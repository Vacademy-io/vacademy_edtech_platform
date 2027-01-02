-- Zoho CRM connector for AI calling (2026-12-11).
--
-- zoho_crm_connection: one connected Zoho CRM account per institute. Tokens are AES-GCM
-- encrypted (TokenEncryptionService). auto_call_since is the moment automatic calling was
-- switched on: a record created in Zoho before it is never called.
CREATE TABLE IF NOT EXISTS zoho_crm_connection (
    institute_id         VARCHAR(255) PRIMARY KEY,
    status               VARCHAR(24)  NOT NULL,
    org_id               VARCHAR(64)  NOT NULL,
    org_name             VARCHAR(255),
    accounts_server      VARCHAR(128) NOT NULL,
    api_domain           VARCHAR(128) NOT NULL,
    refresh_token_enc    TEXT         NOT NULL,
    access_token_enc     TEXT,
    access_expires_at    TIMESTAMPTZ,
    module               VARCHAR(16)  NOT NULL DEFAULT 'Leads',
    agent_id             VARCHAR(255),
    country_code         VARCHAR(4)   NOT NULL DEFAULT '91',
    auto_call            BOOLEAN      NOT NULL DEFAULT FALSE,
    auto_call_since      TIMESTAMPTZ,
    test_mode            BOOLEAN      NOT NULL DEFAULT TRUE,
    daily_limit          INTEGER      NOT NULL DEFAULT 50,
    create_tasks         BOOLEAN      NOT NULL DEFAULT TRUE,
    variable_map         TEXT         NOT NULL DEFAULT '{}',
    status_map           TEXT         NOT NULL DEFAULT '{}',
    cursor_at            TIMESTAMPTZ,
    last_polled_at       TIMESTAMPTZ,
    last_error           VARCHAR(500),
    connected_by         VARCHAR(255),
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

-- zoho_crm_call: one row per Zoho record the connector picked up, and the outbox that writes
-- the finished call back. The unique key is what stops a record being called twice.
CREATE TABLE IF NOT EXISTS zoho_crm_call (
    id             VARCHAR(64)  PRIMARY KEY,
    institute_id   VARCHAR(255) NOT NULL,
    org_id         VARCHAR(64)  NOT NULL,
    module         VARCHAR(16)  NOT NULL,
    record_id      VARCHAR(64)  NOT NULL,
    record_name    VARCHAR(255),
    call_id        VARCHAR(40),
    -- NEW (claimed), CALLING, WRITTEN, SKIPPED, FAILED
    state          VARCHAR(16)  NOT NULL,
    reason         VARCHAR(500),
    steps_done     VARCHAR(100) NOT NULL DEFAULT '',
    attempts       INTEGER      NOT NULL DEFAULT 0,
    next_at        TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_zoho_crm_call_record UNIQUE (institute_id, org_id, module, record_id)
);

CREATE INDEX IF NOT EXISTS idx_zoho_crm_call_due
    ON zoho_crm_call (next_at) WHERE state = 'CALLING';
CREATE INDEX IF NOT EXISTS idx_zoho_crm_call_institute
    ON zoho_crm_call (institute_id, created_at DESC);
