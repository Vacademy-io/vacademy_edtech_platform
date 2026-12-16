-- One date of a recurring class moved on its own. rescheduled_at is the marker: the series edit
-- leaves such a row alone, so it is neither moved back nor re-created at its old slot.
ALTER TABLE session_schedules ADD COLUMN IF NOT EXISTS rescheduled_at TIMESTAMP;
