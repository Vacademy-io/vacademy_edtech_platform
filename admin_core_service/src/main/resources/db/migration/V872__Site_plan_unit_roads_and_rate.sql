-- What a buyer asks about a plot besides its size.
--
-- roads: the sides that open on a road, front first, with the road's width in
-- metres when known: "W:9" or "W:9,S:12" (two sides = corner plot).
-- rate_per_sqft: rupees; empty = the site says "call for the price".
--
-- status also takes HOLD from here on (reserved for a buyer, not booked yet).
ALTER TABLE site_plan_unit ADD COLUMN IF NOT EXISTS roads VARCHAR(64);
ALTER TABLE site_plan_unit ADD COLUMN IF NOT EXISTS rate_per_sqft NUMERIC(10, 2);
