-- Journey status: the reason chosen from a status's reason list (JOURNEY_STATUS_SETTING.status_reasons).
-- Null for every existing row and for statuses without a list; the free-text reason stays in "reason".
ALTER TABLE learner_journey_status ADD COLUMN IF NOT EXISTS reason_category VARCHAR(120);

CREATE INDEX IF NOT EXISTS idx_learner_journey_status_reason_category
    ON learner_journey_status (institute_id, reason_category)
    WHERE reason_category IS NOT NULL;
