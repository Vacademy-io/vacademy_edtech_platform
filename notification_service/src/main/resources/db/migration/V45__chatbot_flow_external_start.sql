-- Chatbot flows started by another system (Zoho CRM, a public API) instead of by the contact.

-- source: who started it ('ZOHO_CRM', ...); NULL = the contact messaged first, as before.
-- external_ref: the caller's own key for this start. Unique, so a retried start never messages twice.
ALTER TABLE chatbot_flow_session ADD COLUMN IF NOT EXISTS source VARCHAR(40);
ALTER TABLE chatbot_flow_session ADD COLUMN IF NOT EXISTS external_ref VARCHAR(191);
CREATE UNIQUE INDEX IF NOT EXISTS uq_chatbot_flow_session_external_ref
    ON chatbot_flow_session (institute_id, external_ref) WHERE external_ref IS NOT NULL;

-- People who replied STOP, by phone number. The existing preference is kept per user account, so it
-- cannot remember someone who has no account here (a lead that only exists in an outside CRM).
CREATE TABLE IF NOT EXISTS whatsapp_opt_out (
    institute_id VARCHAR(255) NOT NULL,
    phone        VARCHAR(20)  NOT NULL,
    opted_out_at TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    PRIMARY KEY (institute_id, phone)
);
