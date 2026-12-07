-- ================================================================================
-- V797: Resize the V796 large packs to fit Razorpay's ₹5,00,000 per-transaction
-- limit (owner 2026-12-07). Totals incl. 18% GST: ₹1,18,000 and ₹4,72,000.
--
--   SCALE        1,18,000 credits  for ₹1,00,000 base  ($1,000)
--   INSTITUTION  4,80,000 credits  for ₹4,00,000 base  ($4,000)   (was 12.8L / ₹10L)
--
-- UPDATEs keyed on code, so this is correct whether or not V796 was ever sold.
-- ================================================================================

UPDATE credit_pack SET credits = 118000, updated_at = CURRENT_TIMESTAMP
WHERE code = 'SCALE';

UPDATE credit_pack
SET credits = 480000,
    metadata = '{"description": "Large networks and universities, high-volume AI use"}'::jsonb,
    updated_at = CURRENT_TIMESTAMP
WHERE code = 'INSTITUTION';

UPDATE credit_pack_price pp
SET amount_minor = CASE pp.currency WHEN 'INR' THEN 40000000 WHEN 'USD' THEN 400000 END,  -- ₹4,00,000 / $4,000
    updated_at = CURRENT_TIMESTAMP
FROM credit_pack p
WHERE pp.pack_id = p.id AND p.code = 'INSTITUTION' AND pp.currency IN ('INR', 'USD');
