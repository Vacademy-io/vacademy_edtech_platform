-- One date of a recurring class moved on its own. The series edit leaves such a row alone
-- (rescheduled_at is the marker); the original date and time are kept for the learners' email.
ALTER TABLE session_schedules ADD COLUMN IF NOT EXISTS rescheduled_at        TIMESTAMP;
ALTER TABLE session_schedules ADD COLUMN IF NOT EXISTS original_meeting_date DATE;
ALTER TABLE session_schedules ADD COLUMN IF NOT EXISTS original_start_time   TIME;
