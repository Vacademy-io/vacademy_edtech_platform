-- How people apply to an intake: the onboarding flow every applicant goes through.
ALTER TABLE intake ADD COLUMN IF NOT EXISTS application_flow_id VARCHAR(255);
ALTER TABLE intake ADD COLUMN IF NOT EXISTS application_max_choices INTEGER NOT NULL DEFAULT 3;
-- Applicants get a login when they start, to fill the steps in themselves.
ALTER TABLE intake ADD COLUMN IF NOT EXISTS applicants_fill_online BOOLEAN NOT NULL DEFAULT FALSE;
CREATE INDEX IF NOT EXISTS idx_intake_application_flow ON intake (application_flow_id) WHERE application_flow_id IS NOT NULL;

-- One application is one run of that flow. The person and the progress are read from the run, never copied here.
CREATE TABLE IF NOT EXISTS admission_application (
    id                     VARCHAR(255) PRIMARY KEY,
    institute_id           VARCHAR(255) NOT NULL,
    intake_id              VARCHAR(255) NOT NULL REFERENCES intake (id),
    onboarding_instance_id VARCHAR(255) NOT NULL REFERENCES onboarding_instance (id) ON DELETE CASCADE,
    number                 BIGINT       NOT NULL,
    created_at             TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_admission_application_run UNIQUE (onboarding_instance_id),
    CONSTRAINT uq_admission_application_number UNIQUE (institute_id, number)
);
CREATE INDEX IF NOT EXISTS idx_admission_application_intake ON admission_application (intake_id);

-- What the person applied for, in order of preference, and what was decided on each.
CREATE TABLE IF NOT EXISTS admission_application_choice (
    id                 VARCHAR(255) PRIMARY KEY,
    application_id     VARCHAR(255) NOT NULL REFERENCES admission_application (id) ON DELETE CASCADE,
    programme_id       VARCHAR(255) NOT NULL REFERENCES intake_programme (id),
    preference         INTEGER      NOT NULL DEFAULT 1,
    decision           VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    offer_expires_on   DATE,
    decided_by_user_id VARCHAR(255),
    decided_at         TIMESTAMP,
    responded_at       TIMESTAMP,
    package_session_id VARCHAR(255),
    CONSTRAINT uq_admission_application_choice UNIQUE (application_id, programme_id)
);
CREATE INDEX IF NOT EXISTS idx_admission_application_choice_programme ON admission_application_choice (programme_id, decision);
