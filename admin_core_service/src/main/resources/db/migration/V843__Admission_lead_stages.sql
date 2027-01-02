-- The lead stage an admission process moves a lead to, set per process. An institute that sets none keeps
-- moving its leads by hand.
CREATE TABLE IF NOT EXISTS admission_stage_rule (
    id             VARCHAR(255) PRIMARY KEY,
    flow_id        VARCHAR(36)  NOT NULL REFERENCES onboarding_flow (id) ON DELETE CASCADE,
    institute_id   VARCHAR(255) NOT NULL,
    moment         VARCHAR(30)  NOT NULL,
    -- For the moment a step is reached.
    step_id        VARCHAR(36)  REFERENCES onboarding_step (id) ON DELETE CASCADE,
    lead_status_id VARCHAR(255) NOT NULL,
    -- What happened before this is left alone.
    on_since       TIMESTAMP    NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_admission_stage_rule ON admission_stage_rule (flow_id, moment, COALESCE(step_id, ''));

-- What was looked at already, so that staff who move a lead back are not overruled.
CREATE TABLE IF NOT EXISTS admission_stage_move (
    run_id     VARCHAR(36)  NOT NULL REFERENCES onboarding_instance (id) ON DELETE CASCADE,
    moment     VARCHAR(80)  NOT NULL,
    result     VARCHAR(20)  NOT NULL,
    created_at TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (run_id, moment)
);
