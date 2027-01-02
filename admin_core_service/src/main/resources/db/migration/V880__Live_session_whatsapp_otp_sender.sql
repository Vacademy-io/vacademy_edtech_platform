-- The WhatsApp number a live session sends its registration OTP from: the channel id of one of
-- the institute's numbers (Settings - WhatsApp - Numbers). NULL is the institute's default number.
ALTER TABLE live_session
    ADD COLUMN IF NOT EXISTS whatsapp_otp_sender VARCHAR(255);
