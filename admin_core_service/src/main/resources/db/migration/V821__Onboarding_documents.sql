-- Papers handed in on a "documents" step of an onboarding flow. Which papers are asked for lives
-- on the step itself (onboarding_step.step_type_config), so an institute adds its own without a
-- change here. New table only.
CREATE TABLE IF NOT EXISTS onboarding_step_document (
    id VARCHAR(255) PRIMARY KEY,
    institute_id VARCHAR(255) NOT NULL,
    step_instance_id VARCHAR(255) NOT NULL,
    document_key VARCHAR(64) NOT NULL,
    document_name VARCHAR(200) NOT NULL,
    files TEXT NOT NULL,                                -- [{file_id, name, type, size}], private storage
    status VARCHAR(20) NOT NULL,                        -- IN_REVIEW | APPROVED | SENT_BACK | REPLACED
    uploaded_by VARCHAR(255) NULL,
    uploaded_by_role VARCHAR(100) NULL,
    uploaded_at TIMESTAMP NOT NULL,
    reviewed_by VARCHAR(255) NULL,
    reviewed_at TIMESTAMP NULL,
    review_note VARCHAR(1000) NULL,
    read_status VARCHAR(20) NOT NULL,                   -- OFF | READING | READ | FAILED
    read_started_at TIMESTAMP NULL,
    read_result TEXT NULL,                              -- what the automatic reading found
    read_error VARCHAR(40) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- One live copy of each paper per person; earlier copies stay as REPLACED.
CREATE UNIQUE INDEX IF NOT EXISTS uq_onboarding_step_document_live
    ON onboarding_step_document (step_instance_id, document_key) WHERE status <> 'REPLACED';

-- Reads printed and bilingual papers (English with an Indian script), so it starts on the model
-- already used for those scripts. Editable in the super-admin portal like every other use case.
INSERT INTO ai_model_defaults (use_case, default_model_id, fallback_model_id, description)
SELECT 'document_read', 'google/gemini-3.1-flash-lite', 'google/gemini-3.5-flash-lite',
       'Reads details from papers uploaded on an onboarding documents step'
 WHERE NOT EXISTS (SELECT 1 FROM ai_model_defaults WHERE use_case = 'document_read');

-- Its own line in the credits history; charged by the tokens used.
INSERT INTO ai_use_case_catalog
    (use_case, feature_group, label, label_template, count_unit_label, model_use_case,
     legacy_request_types, tool_keys, capability_key, default_surface, actor_kind, unit_kind,
     plan_eligible, limit_eligible, reserve_on_authorize, intentionally_separate, display_order, updated_by)
VALUES
    ('document_read', 'crm', 'Reading uploaded documents', NULL, 'documents', 'document_read',
     '{}', '{}', NULL, 'INTERNAL', 'SYSTEM', 'TOKENS',
     TRUE, TRUE, FALSE, FALSE, 84, 'V821')
ON CONFLICT (use_case) DO NOTHING;
