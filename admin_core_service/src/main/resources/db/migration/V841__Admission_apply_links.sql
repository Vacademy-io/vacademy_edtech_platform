-- The personal link a family opens to apply: one per enquiry and intake, the same one in every message.
CREATE TABLE IF NOT EXISTS admission_apply_link (
    id              VARCHAR(255) PRIMARY KEY,
    institute_id    VARCHAR(255) NOT NULL,
    intake_id       VARCHAR(255) NOT NULL REFERENCES intake (id) ON DELETE CASCADE,
    response_id     VARCHAR(255) NOT NULL REFERENCES audience_response (id) ON DELETE CASCADE,
    code            VARCHAR(64)  NOT NULL,
    first_opened_at TIMESTAMP,
    -- When somebody applied through this link. Applications staff start are found from the person instead.
    applied_at      TIMESTAMP,
    created_at      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_admission_apply_link_code UNIQUE (code),
    CONSTRAINT uq_admission_apply_link_lead UNIQUE (response_id, intake_id)
);
CREATE INDEX IF NOT EXISTS idx_admission_apply_link_intake ON admission_apply_link (intake_id);
