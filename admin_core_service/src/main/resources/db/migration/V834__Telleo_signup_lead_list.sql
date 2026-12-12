-- V834: every Telleo self sign-up becomes a lead in our own CRM, as Evalezy's do.
--
-- ProductDemoLeadService already captures each product sign-up (trial, Buy, demo) into the list
-- "Product <name> ( Instant - Demo )" of the institute set as demo_leads_institute_id. Evalezy has
-- it set; Telleo never had, so its sign-ups reached no list. Give Telleo the same institute (our
-- admin CRM, where "Product Evalezy ( Instant - Demo )" lives). The list is created on the first
-- lead. Editable afterwards on the health dashboard's Products page; an id already set is kept.
UPDATE ai_platform_settings t
   SET setting_value = jsonb_set(t.setting_value, '{demo_leads_institute_id}',
                                 COALESCE(NULLIF(NULLIF(e.setting_value -> 'demo_leads_institute_id', '""'::jsonb), 'null'::jsonb),
                                          '"ca3c4734-7913-48a8-b116-f8f7e0c60eba"'::jsonb), true),
       updated_by    = 'V834',
       updated_at    = CURRENT_TIMESTAMP
  FROM (SELECT (SELECT setting_value FROM ai_platform_settings WHERE setting_key = 'product.evalezy') AS setting_value) e
 WHERE t.setting_key = 'product.telleo'
   AND COALESCE(t.setting_value ->> 'demo_leads_institute_id', '') = '';

-- Telleo sign-ups made before this: SignupLeadsBackfillJob adds every institute of the product to
-- that list once, on the first start after this migration, then deletes this marker. Adding the
-- leads sends nothing and fires no sign-up alert; a person already in the list is skipped.
INSERT INTO ai_platform_settings (setting_key, setting_value, updated_by, updated_at)
SELECT 'signup_leads_backfill.telleo', '{}'::jsonb, 'V834', CURRENT_TIMESTAMP
 WHERE EXISTS (SELECT 1 FROM ai_platform_settings
                WHERE setting_key = 'product.telleo'
                  AND COALESCE(setting_value ->> 'demo_leads_institute_id', '') <> '')
ON CONFLICT (setting_key) DO NOTHING;
