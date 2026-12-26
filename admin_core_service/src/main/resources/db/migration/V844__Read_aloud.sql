-- Read aloud in lessons (ai_service /read-aloud/v1). The institute turns it on in
-- Student Display Settings; its default voice is the learner's own device (free).
-- The two AI voices are charged by length, for newly made audio only.
-- Must agree with DEFAULT_TOOL_PRICING in ai_service/app/services/tool_cost_estimator.py.
INSERT INTO ai_tool_pricing (tool_key, request_type, flat_base_credits, per_unit_credits, unit_field, params_json)
VALUES
    ('read_aloud_natural', 'tts_premium', 0, 1, 'chars', '{"chars_per_unit": "1000"}'::jsonb),
    ('read_aloud_premium', 'tts_premium', 0, 1, 'chars', '{"chars_per_unit": "250"}'::jsonb)
ON CONFLICT (tool_key) DO NOTHING;

INSERT INTO ai_use_case_catalog
    (use_case, feature_group, label, label_template, count_unit_label, model_use_case,
     legacy_request_types, tool_keys, capability_key, default_surface, actor_kind, unit_kind,
     plan_eligible, limit_eligible, reserve_on_authorize, intentionally_separate, display_order, updated_by)
VALUES
    ('read_aloud', 'tutor', 'Read aloud in lessons', NULL, 'requests', NULL,
     '{}', '{read_aloud_natural,read_aloud_premium}', NULL, 'LEARNER_APP', 'USER', 'CHARS',
     TRUE, TRUE, FALSE, FALSE, 69, 'V844')
ON CONFLICT (use_case) DO NOTHING;
