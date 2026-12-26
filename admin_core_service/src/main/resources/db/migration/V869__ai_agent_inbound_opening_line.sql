-- A separate opening line for INCOMING calls.
--
-- One agent can both place and answer calls, but opening_line is written for the calls we
-- place. When the call row is INBOUND and this column is not blank, the voice bot is given
-- this line instead (VoiceBotInternalController.callContext).
--
-- NULL = use opening_line, which is every agent that existed before this migration.
-- Nullable, no default: no table rewrite. Same form as V504 and V615 on this table, so it
-- needs only the table ownership those already ran with.
ALTER TABLE ai_agent ADD COLUMN IF NOT EXISTS inbound_opening_line TEXT;
