-- Two more kinds of payment line (platform_payment_item.item_kind):
--   PRODUCT_PAGES  pages bought on a product workspace (Evalezy top-up): credits, no catalogue pack
--   SETUP_FEE      the one-time setup and support charge of a product workspace: no credits
-- The page top-up wrote its line as CREDIT_PACK without a pack, which ck_ppi_pack_required refuses,
-- so every page purchase failed when its payment row was saved. CREDIT_PACK keeps needing a pack.
ALTER TABLE platform_payment_item DROP CONSTRAINT IF EXISTS ck_ppi_item_kind;
ALTER TABLE platform_payment_item ADD CONSTRAINT ck_ppi_item_kind
    CHECK (item_kind IN ('CREDIT_PACK', 'AI_SUBSCRIPTION', 'PRODUCT_PAGES', 'SETUP_FEE'));
