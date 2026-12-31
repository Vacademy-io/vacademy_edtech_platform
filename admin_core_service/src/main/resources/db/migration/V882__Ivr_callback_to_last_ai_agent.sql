-- V882: an AI_AGENT step can answer a callback with the agent that last called the person.
--
-- An institute with several outbound agents on one number has one inbound menu, so every
-- callback reached the menu's agent. Off by default: existing menus keep their agent.
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '5min';

ALTER TABLE ivr_node ADD COLUMN IF NOT EXISTS callback_to_last_agent BOOLEAN NOT NULL DEFAULT FALSE;

-- The lookup runs while the caller waits. Same phone expression as
-- AiCallQueueItemRepository.findLastDialledAgent. About 270k rows on 2026-12-31.
CREATE INDEX IF NOT EXISTS idx_ai_call_queue_phone_last10
    ON ai_call_queue (institute_id, (RIGHT(regexp_replace(phone_number, '[^0-9]', '', 'g'), 10)), dispatched_at DESC)
    WHERE status = 'DIALED';
