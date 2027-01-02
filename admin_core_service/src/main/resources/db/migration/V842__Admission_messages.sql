-- What families are sent on the way from enquiry to admission, set per process. Nothing is sent
-- until an institute switches a message on.
CREATE TABLE IF NOT EXISTS admission_message_plan (
    flow_id            VARCHAR(36) PRIMARY KEY REFERENCES onboarding_flow (id) ON DELETE CASCADE,
    institute_id       VARCHAR(255) NOT NULL,
    language           VARCHAR(10)  NOT NULL DEFAULT 'en',
    time_zone          VARCHAR(60)  NOT NULL DEFAULT 'Asia/Kolkata',
    -- Inviting enquiries to apply.
    invite_on          BOOLEAN      NOT NULL DEFAULT FALSE,
    invite_on_since    TIMESTAMP,
    invite_everybody   BOOLEAN      NOT NULL DEFAULT FALSE,
    invite_after_days  INTEGER      NOT NULL DEFAULT 2,
    invite_every_days  INTEGER      NOT NULL DEFAULT 4,
    -- Lead stages that stop the invitations, separated by commas. Converted and Lost always do.
    invite_stop_stages TEXT,
    invite_then_staff  BOOLEAN      NOT NULL DEFAULT TRUE,
    version            INTEGER      NOT NULL DEFAULT 0,
    updated_by_user_id VARCHAR(255),
    updated_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS admission_message (
    id                 VARCHAR(255) PRIMARY KEY,
    flow_id            VARCHAR(36)  NOT NULL REFERENCES onboarding_flow (id) ON DELETE CASCADE,
    institute_id       VARCHAR(255) NOT NULL,
    moment             VARCHAR(30)  NOT NULL,
    step_id            VARCHAR(36),
    after_days         INTEGER      NOT NULL DEFAULT 0,
    position           INTEGER      NOT NULL DEFAULT 0,
    is_on              BOOLEAN      NOT NULL DEFAULT FALSE,
    on_since           TIMESTAMP,
    by_whatsapp        BOOLEAN      NOT NULL DEFAULT TRUE,
    by_email           BOOLEAN      NOT NULL DEFAULT TRUE,
    subject            VARCHAR(255) NOT NULL,
    body               TEXT         NOT NULL,
    -- The approved WhatsApp wording in use, and the one waiting for approval after a change.
    whatsapp_template  VARCHAR(100),
    whatsapp_waiting   VARCHAR(100),
    status             VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    created_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_admission_message_flow ON admission_message (flow_id) WHERE status = 'ACTIVE';

-- One row per message and person (or step, or offer), written before sending: never sent twice.
CREATE TABLE IF NOT EXISTS admission_message_delivery (
    id           VARCHAR(255) PRIMARY KEY,
    institute_id VARCHAR(255) NOT NULL,
    flow_id      VARCHAR(36)  NOT NULL,
    message_id   VARCHAR(255) NOT NULL,
    moment       VARCHAR(30)  NOT NULL,
    subject_key  VARCHAR(255) NOT NULL,
    user_id      VARCHAR(255) NOT NULL,
    channel      VARCHAR(20),
    status       VARCHAR(20)  NOT NULL,
    title        VARCHAR(255),
    error        VARCHAR(500),
    created_at   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_admission_message_delivery UNIQUE (message_id, subject_key)
);
CREATE INDEX IF NOT EXISTS idx_admission_message_delivery_person ON admission_message_delivery (user_id, created_at);
CREATE INDEX IF NOT EXISTS idx_admission_message_delivery_subject ON admission_message_delivery (flow_id, subject_key);

-- Staff stopped the messages of this process for one family.
CREATE TABLE IF NOT EXISTS admission_message_pause (
    flow_id           VARCHAR(36)  NOT NULL REFERENCES onboarding_flow (id) ON DELETE CASCADE,
    user_id           VARCHAR(255) NOT NULL,
    paused_by_user_id VARCHAR(255),
    created_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (flow_id, user_id)
);
