-- Per-pool choice to also tell a counsellor by email and / or WhatsApp when a lead of the pool's
-- lists is assigned to them. The bell alert is sent whatever is set here. Off for every existing
-- pool, so nothing new is sent until an admin switches it on.
-- whatsapp_template_variables: JSON object, template placeholder -> field (see PoolMessageField).
-- Constant defaults make the ADD COLUMNs a metadata-only change.
ALTER TABLE counselor_pool
    ADD COLUMN IF NOT EXISTS notify_email BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS notify_whatsapp BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS whatsapp_template_name VARCHAR(255),
    ADD COLUMN IF NOT EXISTS whatsapp_template_language VARCHAR(20),
    ADD COLUMN IF NOT EXISTS whatsapp_template_variables TEXT;
