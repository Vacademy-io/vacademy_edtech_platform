-- ================================================================================
-- V796: Two large AI credit packs (owner ask 2026-12-07)
--
--   SCALE        1,20,000 credits  for ₹1,00,000 base  ($1,000)
--   INSTITUTION 12,80,000 credits  for ₹10,00,000 base ($10,000)
--
-- Prices are tax-exclusive base like every other pack; GST (18%) is added at
-- order time. credit_pack(_price).id has no DB default since V244, so ids are
-- given explicitly (deterministic so every environment gets the same rows).
-- ================================================================================

INSERT INTO credit_pack (id, code, name, credits, display_order, badge, metadata)
VALUES
    ('a0000000-0000-4000-8000-000000000011', 'SCALE', 'Scale', 120000, 50, NULL,
     '{"description": "Multi-branch institutes, high-volume AI use"}'::jsonb),
    ('a0000000-0000-4000-8000-000000000021', 'INSTITUTION', 'Institution', 1280000, 60, NULL,
     '{"description": "Large networks and universities, a full year of AI"}'::jsonb)
ON CONFLICT (code) DO NOTHING;

INSERT INTO credit_pack_price (id, pack_id, currency, amount_minor, is_tax_inclusive)
SELECT v.id, p.id, v.currency, v.amount_minor, FALSE
FROM (VALUES
    ('a0000000-0000-4000-8000-000000000012', 'SCALE',       'INR', 10000000::bigint),   -- ₹1,00,000
    ('a0000000-0000-4000-8000-000000000013', 'SCALE',       'USD',   100000::bigint),   -- $1,000
    ('a0000000-0000-4000-8000-000000000022', 'INSTITUTION', 'INR', 100000000::bigint),  -- ₹10,00,000
    ('a0000000-0000-4000-8000-000000000023', 'INSTITUTION', 'USD',  1000000::bigint)    -- $10,000
) AS v(id, code, currency, amount_minor)
JOIN credit_pack p ON p.code = v.code
ON CONFLICT (pack_id, currency) DO NOTHING;
