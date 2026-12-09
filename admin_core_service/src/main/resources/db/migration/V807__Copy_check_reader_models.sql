-- google/gemini-2.5-flash was withdrawn by its provider: Indian-script answer copies could not be
-- read, and it was the fallback model of most AI features. Every statement here is safe to repeat.

INSERT INTO ai_models (model_id, name, provider, category, tier, is_free, credit_multiplier, max_tokens,
                       context_window, input_price_per_1m, output_price_per_1m, supports_images,
                       quality_score, speed_score, display_order, description)
VALUES ('google/gemini-3.1-flash-lite', 'Gemini 3.1 Flash Lite', 'Google', 'general', 'standard', FALSE, 1.5,
        65536, 1048576, 0.25, 1.50, TRUE, 4, 5, 6,
        'Reads handwriting in Indian scripts for the AI copy check.'),
       ('google/gemini-3.5-flash-lite', 'Gemini 3.5 Flash Lite', 'Google', 'general', 'standard', FALSE, 1.5,
        65536, 1048576, 0.30, 2.50, TRUE, 4, 5, 7,
        'Different-vendor fallback; reads Urdu-family scripts for the AI copy check.')
ON CONFLICT (model_id) DO NOTHING;

INSERT INTO ai_model_defaults (use_case, default_model_id, fallback_model_id, description)
SELECT 'copy_check_indic_reader', 'google/gemini-3.1-flash-lite', 'google/gemini-3.5-flash-lite',
       'Copy-check handwriting reader and language check for Indian scripts'
 WHERE NOT EXISTS (SELECT 1 FROM ai_model_defaults WHERE use_case = 'copy_check_indic_reader');

-- A reader row added by hand on the withdrawn model goes to the reader, not the general fallback.
UPDATE ai_model_defaults
   SET default_model_id = 'google/gemini-3.1-flash-lite', updated_at = CURRENT_TIMESTAMP
 WHERE use_case = 'copy_check_indic_reader' AND default_model_id = 'google/gemini-2.5-flash';

-- The English language check was moved to the withdrawn model on 2026-11-27 to help Hindi copies,
-- which now have their own reader above.
UPDATE ai_model_defaults
   SET default_model_id = 'z-ai/glm-5.3-flash', updated_at = CURRENT_TIMESTAMP
 WHERE use_case = 'language_check' AND default_model_id = 'google/gemini-2.5-flash';

UPDATE ai_model_defaults
   SET default_model_id = 'google/gemini-3.5-flash-lite', updated_at = CURRENT_TIMESTAMP
 WHERE default_model_id = 'google/gemini-2.5-flash';

UPDATE ai_model_defaults
   SET fallback_model_id = 'google/gemini-3.5-flash-lite', updated_at = CURRENT_TIMESTAMP
 WHERE fallback_model_id = 'google/gemini-2.5-flash';

UPDATE ai_model_stage_assignments
   SET model_id = 'google/gemini-3.5-flash-lite', updated_at = now()
 WHERE model_id = 'google/gemini-2.5-flash';

UPDATE ai_model_stage_assignments
   SET fallback_model_id = 'google/gemini-3.5-flash-lite', updated_at = now()
 WHERE fallback_model_id = 'google/gemini-2.5-flash';

UPDATE ai_models
   SET is_active = FALSE, updated_at = CURRENT_TIMESTAMP
 WHERE model_id = 'google/gemini-2.5-flash';
