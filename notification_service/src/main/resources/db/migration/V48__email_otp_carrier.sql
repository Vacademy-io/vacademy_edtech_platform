-- The institute whose own WhatsApp account or email template carried the code; null when the
-- platform's did. A sign-in checks it against the account the code would open.
ALTER TABLE email_otp ADD COLUMN IF NOT EXISTS carrier VARCHAR(255);
