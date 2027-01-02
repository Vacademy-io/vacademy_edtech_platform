-- First-party analytics for the public pages outside catalogue sites: invite
-- links, product pages, audience (lead) forms and the payment pages.
--
-- WHY: an institute can connect its own GA4 / Meta Pixel, but most never do,
-- and that data cannot be joined to the leads and payments in our database.
-- These pages now send the same no-PII beacon the catalogue sites already use,
-- so the admin dashboard can show visits, the funnel and conversions per link
-- without any setup.
--
-- Reuses catalogue_page_event (same endpoint, rate limiter and daily-rotating
-- visitor hash) instead of a parallel table. page_type tells the two apart:
-- existing rows and catalogue sites are 'catalogue'.
ALTER TABLE catalogue_page_event
    ADD COLUMN IF NOT EXISTS page_type VARCHAR(32) NOT NULL DEFAULT 'catalogue';

-- The invite code / product page code / audience id the event belongs to, and
-- its name at the time, so the dashboard can rank links without a join per row.
ALTER TABLE catalogue_page_event
    ADD COLUMN IF NOT EXISTS entity_id VARCHAR(64);
ALTER TABLE catalogue_page_event
    ADD COLUMN IF NOT EXISTS entity_name VARCHAR(255);

-- Checkout / purchase value as the browser saw it. Reporting only: payments
-- of record stay in payment_log.
ALTER TABLE catalogue_page_event
    ADD COLUMN IF NOT EXISTS amount NUMERIC(14, 2);
ALTER TABLE catalogue_page_event
    ADD COLUMN IF NOT EXISTS currency VARCHAR(8);

-- The public-pages widget reads one institute and page family over a range.
CREATE INDEX IF NOT EXISTS idx_cpe_institute_pagetype_created
    ON catalogue_page_event (institute_id, page_type, created_at);
