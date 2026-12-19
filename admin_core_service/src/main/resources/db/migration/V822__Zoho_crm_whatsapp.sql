-- Zoho CRM connector: WhatsApp chatbot flows for Zoho records.
--
-- wa_new_lead_flow: flow started for each new record; wa_new_lead_since works like auto_call_since.
-- wa_result_flows:  {call result: flow id}, with "not_connected" for a call nobody answered.
-- wa_answer_map:    {question key: Zoho field} for the flow's questions.
ALTER TABLE zoho_crm_connection ADD COLUMN IF NOT EXISTS wa_new_lead_flow VARCHAR(255);
ALTER TABLE zoho_crm_connection ADD COLUMN IF NOT EXISTS wa_new_lead_since TIMESTAMPTZ;
ALTER TABLE zoho_crm_connection ADD COLUMN IF NOT EXISTS wa_result_flows TEXT NOT NULL DEFAULT '{}';
ALTER TABLE zoho_crm_connection ADD COLUMN IF NOT EXISTS wa_answer_map TEXT NOT NULL DEFAULT '{}';

-- One row per WhatsApp chat the connector starts: the queue that starts it, then the outbox that
-- writes it back. The unique key is what stops a record being messaged twice for one reason.
CREATE TABLE IF NOT EXISTS zoho_crm_chat (
    id             VARCHAR(64)  PRIMARY KEY,
    institute_id   VARCHAR(255) NOT NULL,
    org_id         VARCHAR(64)  NOT NULL,
    module         VARCHAR(16)  NOT NULL,
    record_id      VARCHAR(64)  NOT NULL,
    record_name    VARCHAR(255),
    -- NEW_LEAD, AFTER_CALL
    moment         VARCHAR(16)  NOT NULL,
    flow_id        VARCHAR(255) NOT NULL,
    phone          VARCHAR(20)  NOT NULL,
    variables      TEXT         NOT NULL DEFAULT '{}',
    session_id     VARCHAR(255),
    -- NEW (waiting to start), CHATTING, WRITTEN, SKIPPED, FAILED
    state          VARCHAR(16)  NOT NULL,
    reason         VARCHAR(500),
    steps_done     VARCHAR(100) NOT NULL DEFAULT '',
    noted_messages INTEGER      NOT NULL DEFAULT 0,
    next_at        TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    started_at     TIMESTAMPTZ,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_zoho_crm_chat_record UNIQUE (institute_id, org_id, module, record_id, moment)
);

CREATE INDEX IF NOT EXISTS idx_zoho_crm_chat_due
    ON zoho_crm_chat (next_at) WHERE state IN ('NEW', 'CHATTING');
CREATE INDEX IF NOT EXISTS idx_zoho_crm_chat_institute
    ON zoho_crm_chat (institute_id, created_at DESC);
