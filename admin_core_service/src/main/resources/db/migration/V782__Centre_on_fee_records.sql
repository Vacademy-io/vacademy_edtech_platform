-- The centre (sub-organisation) a fee bill, a payment and an invoice belong to, so they can be
-- listed and totalled per centre. Additive and nullable: nothing is filled here. New rows are
-- stamped by the application; existing rows are filled by the batched backfill job, never by
-- a migration (these tables are busy and a table-wide UPDATE would hold row locks for long).
--
-- ADD COLUMN of a nullable column with no default only changes the catalogue; it needs the
-- table lock for an instant. If that lock is not free within 10 s the migration fails cleanly
-- and the next deploy retries (as in V577). SET LOCAL ends with this migration's transaction.
SET LOCAL lock_timeout = '10s';

ALTER TABLE student_fee_payment ADD COLUMN IF NOT EXISTS sub_org_id VARCHAR(255) NULL;
ALTER TABLE payment_log         ADD COLUMN IF NOT EXISTS sub_org_id VARCHAR(255) NULL;
ALTER TABLE invoice             ADD COLUMN IF NOT EXISTS sub_org_id VARCHAR(255) NULL;

-- Partial indexes for the centre-filtered lists and totals. Every existing row has a null
-- centre when this runs, so each build is one pass over the table that stores nothing; writes
-- to the table wait for that pass, reads do not. Plain CREATE INDEX rather than CONCURRENTLY,
-- as in V603 / V771: Flyway runs a migration inside a transaction, and CONCURRENTLY is only
-- possible in a file holding nothing but non-transactional statements (V404).
--
-- A filter on "no centre" (sub_org_id IS NULL) is not served by these; it keeps using the
-- institute / plan indexes the unfiltered queries use today.
CREATE INDEX IF NOT EXISTS idx_sfp_sub_org_due
    ON student_fee_payment (sub_org_id, due_date)
    WHERE sub_org_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_payment_log_sub_org_created
    ON payment_log (sub_org_id, created_at DESC)
    WHERE sub_org_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_invoice_institute_sub_org_created
    ON invoice (institute_id, sub_org_id, created_at DESC)
    WHERE sub_org_id IS NOT NULL;
