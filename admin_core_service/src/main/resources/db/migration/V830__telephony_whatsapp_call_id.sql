-- WhatsApp call ids (wacid.…) can be longer than the 64 characters a carrier's
-- call id needs. Widening a varchar does not rewrite the table or its indexes.
SET LOCAL lock_timeout = '10s';
ALTER TABLE telephony_call_log ALTER COLUMN provider_call_id TYPE VARCHAR(255);
