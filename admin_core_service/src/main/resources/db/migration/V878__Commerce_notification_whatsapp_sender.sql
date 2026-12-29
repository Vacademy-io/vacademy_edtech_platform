-- The WhatsApp number an order message goes from (channel id), now that an institute can
-- have several. NULL sends from the default number, as before.
ALTER TABLE commerce_notification_setting ADD COLUMN IF NOT EXISTS whatsapp_sender VARCHAR(255);
