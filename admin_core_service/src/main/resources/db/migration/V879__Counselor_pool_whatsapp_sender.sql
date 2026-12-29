-- The WhatsApp number a pool's lead alerts go from (channel id), now that an institute can
-- have several. NULL sends from the default number, as before.
ALTER TABLE counselor_pool ADD COLUMN IF NOT EXISTS whatsapp_sender VARCHAR(255);
