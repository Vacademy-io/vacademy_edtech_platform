-- Who looks after a step and by when, set on the step and copied to each person's copy of it.
ALTER TABLE onboarding_step ADD COLUMN IF NOT EXISTS owner_rule VARCHAR(20);
ALTER TABLE onboarding_step ADD COLUMN IF NOT EXISTS owner_user_id VARCHAR(255);
ALTER TABLE onboarding_step ADD COLUMN IF NOT EXISTS due_in_days INTEGER;

ALTER TABLE onboarding_step_instance ADD COLUMN IF NOT EXISTS owner_user_id VARCHAR(255);
ALTER TABLE onboarding_step_instance ADD COLUMN IF NOT EXISTS due_at TIMESTAMP;
-- What a task, exam or interview step has recorded so far (JSON, shape depends on the step type).
ALTER TABLE onboarding_step_instance ADD COLUMN IF NOT EXISTS step_data TEXT;

ALTER TABLE onboarding_instance ADD COLUMN IF NOT EXISTS stop_reason TEXT;
ALTER TABLE onboarding_instance ADD COLUMN IF NOT EXISTS stopped_by_user_id VARCHAR(255);

CREATE INDEX IF NOT EXISTS idx_onboarding_step_instance_open_owner
    ON onboarding_step_instance (owner_user_id) WHERE status = 'IN_PROGRESS';
