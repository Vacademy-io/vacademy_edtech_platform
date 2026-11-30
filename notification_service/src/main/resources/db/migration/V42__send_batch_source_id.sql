-- A large bulk send reaches notification-service in parts (one send_batch row each). source_id is the
-- caller's options.sourceId, the same on every part, so progress and the time left can be shown for
-- the whole send rather than per part.
ALTER TABLE send_batch ADD COLUMN IF NOT EXISTS source_id VARCHAR(255);

CREATE INDEX IF NOT EXISTS idx_send_batch_institute_source_id
    ON send_batch (institute_id, source_id)
    WHERE source_id IS NOT NULL;
