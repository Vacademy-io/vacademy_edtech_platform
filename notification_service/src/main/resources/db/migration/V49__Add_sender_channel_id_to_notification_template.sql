-- WhatsApp templates belong to the WhatsApp Business account of a number. An institute can now
-- send from several numbers (Settings - WhatsApp - Numbers), so a template row says which number
-- it was synced from or submitted to. NULL is the institute's default number, as every row was.
ALTER TABLE notification_template ADD COLUMN IF NOT EXISTS sender_channel_id VARCHAR(255);

-- The same template name can be approved on two numbers: one row each.
DROP INDEX IF EXISTS idx_wa_template_name;
CREATE UNIQUE INDEX IF NOT EXISTS idx_notification_template_name_sender
    ON notification_template (institute_id, name, language, COALESCE(sender_channel_id, ''));

CREATE INDEX IF NOT EXISTS idx_notification_template_sender
    ON notification_template (institute_id, sender_channel_id);
