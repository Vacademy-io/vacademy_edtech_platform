-- For a WhatsApp template binding (result messages, learner credentials): the WhatsApp number
-- it goes from (channel id), now that an institute can have several. NULL sends from the
-- default number, as before.
ALTER TABLE notification_event_config ADD COLUMN IF NOT EXISTS whatsapp_sender VARCHAR(255);
