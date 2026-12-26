-- WhatsApp calls (Meta Cloud API Calling) placed or received from the WhatsApp Inbox.
-- One row per call; id is Meta's call id (wacid...), so a webhook retry updates the same row.
CREATE TABLE IF NOT EXISTS whatsapp_call (
    id               VARCHAR(255) PRIMARY KEY,
    institute_id     VARCHAR(255) NOT NULL,
    phone            VARCHAR(30)  NOT NULL,
    -- BUSINESS_INITIATED (we rang the learner) | USER_INITIATED (the learner rang us)
    direction        VARCHAR(20)  NOT NULL,
    -- INITIATED | RINGING | ACCEPTED | COMPLETED | MISSED | REJECTED | FAILED
    status           VARCHAR(20)  NOT NULL,
    started_by       VARCHAR(255),
    -- Browser <-> Meta session descriptions. Answer: what the browser applies for a call we placed.
    -- Offer: what the browser answers for a call the learner placed. Kept only while the call is live.
    sdp_offer        TEXT,
    sdp_answer       TEXT,
    started_at       TIMESTAMPTZ,
    ended_at         TIMESTAMPTZ,
    duration_seconds INTEGER,
    error_code       VARCHAR(20),
    error_message    TEXT,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_whatsapp_call_inst_phone ON whatsapp_call (institute_id, phone, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_whatsapp_call_ringing ON whatsapp_call (institute_id, status, created_at DESC);
