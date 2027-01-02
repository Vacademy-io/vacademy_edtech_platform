-- Plivo Koyal TTS on the call card's vendor-cost side.
--
-- Plivo's launch post (plivo.com/blog/introducing-koyal-text-to-speech, read
-- 2026-11-30): "$0.0065/min, or Rs 0.65/min in India", where "a minute of speech
-- is counted as 1,000 characters" = Rs 0.65 per 1K characters.
-- The card stores TTS per CALL-MINUTE on the same 779 chars/call-min basis as
-- every other engine: 0.65 / 1000 x 779 = Rs 0.5064. Calls with metered
-- characters (diagnostics.tts.chars) are priced on those instead.
-- Component 'tts_plivo' is the voice; 'plivo' stays the telephony line.
-- Vendor cost only: what an institute is billed is not changed here.
INSERT INTO voice_call_rate_card (component, inr_per_min, kind, is_measured, notes)
SELECT 'tts_plivo', 0.5064, 'COST', false,
       'Plivo Koyal Rs 0.65/1K chars x 779 chars/call-min (launch post 2026-11-30)'
WHERE NOT EXISTS (SELECT 1 FROM voice_call_rate_card
                  WHERE component = 'tts_plivo' AND is_active);
