-- A class date moved into the slot of another class can use that class's meeting room.
-- Holds the id of the session_schedules row whose room it uses; NULL (every existing row) = its own room.
ALTER TABLE session_schedules ADD COLUMN IF NOT EXISTS shared_room_schedule_id VARCHAR(255);

-- Partial index: only the few moved dates that share a room are in it. The BBB attendance callback looks
-- up the dates that use a class's room once per meeting end. Plain build, as in V465: the table is small
-- and every row is NULL here, so the lock lasts milliseconds.
CREATE INDEX IF NOT EXISTS idx_session_schedules_shared_room
    ON session_schedules (shared_room_schedule_id) WHERE shared_room_schedule_id IS NOT NULL;
