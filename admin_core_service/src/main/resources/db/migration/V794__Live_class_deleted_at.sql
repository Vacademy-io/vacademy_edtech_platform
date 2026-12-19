-- Live-class usage (Settings → Live class usage) charges classes an institute
-- deleted after they had already run. Until now a delete only flipped status,
-- so when it happened was lost. deleted_at (UTC) records it from here on;
-- older deleted rows stay NULL and are judged by attendance/recordings.
ALTER TABLE session_schedules ADD COLUMN IF NOT EXISTS deleted_at TIMESTAMP;
ALTER TABLE live_session ADD COLUMN IF NOT EXISTS deleted_at TIMESTAMP;
