-- Custom-field filters of a campaign recipient row (a product, a product role, a tag or a
-- campaign narrowed by e.g. Job Title). They were never stored, so a filtered product was
-- sent to everyone in it. JSON array of {customFieldId, fieldName, fieldValue, operator}.
ALTER TABLE announcement_recipients ADD COLUMN IF NOT EXISTS custom_field_filters TEXT;

-- recipient_name also carries the JSON of per-row exclusions and of CUSTOM_FIELD_FILTER
-- rows. At 255 characters a few filter values or exclusions no longer fit and the save fails.
ALTER TABLE announcement_recipients ALTER COLUMN recipient_name TYPE TEXT;
