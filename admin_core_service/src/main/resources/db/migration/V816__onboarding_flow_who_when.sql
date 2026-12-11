-- Who an onboarding flow is for, and what starts it on its own.
-- Both are small JSON documents read and written as a whole with the flow (same reasoning as
-- role_access / fields_config in V383). NULL audience_rule = everyone; NULL start_rule = staff
-- start it by hand, which is how every existing flow keeps working.
ALTER TABLE onboarding_flow ADD COLUMN IF NOT EXISTS audience_rule TEXT;
ALTER TABLE onboarding_flow ADD COLUMN IF NOT EXISTS start_rule TEXT;
