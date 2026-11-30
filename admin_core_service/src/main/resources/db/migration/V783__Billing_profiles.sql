-- Billing profiles: a named seller identity (legal name, tax id, address, document numbering
-- series, document branding, bank details, accepted offline payment modes) that an institute
-- can set as its default or assign to a centre (sub-organisation). Additive: an institute with
-- no row here keeps its documents, numbers and settings exactly as they are.
--
-- Two new tables and one nullable column. Nothing is filled here; no existing row changes.
-- ADD COLUMN of a nullable column with no default only changes the catalogue; if the table
-- lock is not free within 10 s the migration fails cleanly and the next deploy retries (as in
-- V577 / V782). SET LOCAL ends with this migration's transaction.
SET LOCAL lock_timeout = '10s';

CREATE TABLE IF NOT EXISTS billing_profile (
    id                    VARCHAR(255) NOT NULL,
    institute_id          VARCHAR(255) NOT NULL,
    name                  VARCHAR(255) NOT NULL,
    status                VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    is_default            BOOLEAN      NOT NULL DEFAULT FALSE,
    -- seller identity
    display_name          VARCHAR(512),
    legal_name            VARCHAR(512),
    tax_id_label          VARCHAR(64),
    tax_id                VARCHAR(64),
    tax_ids_json          TEXT,
    address_line          TEXT,
    city                  VARCHAR(255),
    state                 VARCHAR(255),
    state_code            VARCHAR(16),
    pin_code              VARCHAR(32),
    country               VARCHAR(255),
    contact_phone         VARCHAR(64),
    contact_email         VARCHAR(320),
    website               VARCHAR(512),
    -- document numbering: a prefix gives the profile its own series
    number_prefix         VARCHAR(24),
    series_key            VARCHAR(12)  NOT NULL,
    number_start_from     BIGINT       NOT NULL DEFAULT 0,
    -- document branding
    logo_file_id          VARCHAR(255),
    footer_text           TEXT,
    terms_text            TEXT,
    bank_details          TEXT,
    -- comma-separated offline payment modes accepted; null = no restriction
    offline_payment_modes VARCHAR(512),
    created_by            VARCHAR(255),
    updated_by            VARCHAR(255),
    created_at            TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at            TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT billing_profile_pkey PRIMARY KEY (id),
    CONSTRAINT uq_billing_profile_series_key UNIQUE (institute_id, series_key)
);

CREATE INDEX IF NOT EXISTS idx_billing_profile_institute
    ON billing_profile (institute_id, status);

-- At most one active default per institute.
CREATE UNIQUE INDEX IF NOT EXISTS uq_billing_profile_default
    ON billing_profile (institute_id)
    WHERE is_default AND status = 'ACTIVE';

-- Two series of one institute never share a prefix, so their numbers cannot meet.
CREATE UNIQUE INDEX IF NOT EXISTS uq_billing_profile_prefix
    ON billing_profile (institute_id, lower(number_prefix))
    WHERE number_prefix IS NOT NULL AND status <> 'DELETED';

-- Which profile a centre uses. One row per centre.
CREATE TABLE IF NOT EXISTS billing_profile_centre (
    sub_org_id         VARCHAR(255) NOT NULL,
    institute_id       VARCHAR(255) NOT NULL,
    billing_profile_id VARCHAR(255) NOT NULL,
    created_by         VARCHAR(255),
    created_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT billing_profile_centre_pkey PRIMARY KEY (sub_org_id)
);

CREATE INDEX IF NOT EXISTS idx_billing_profile_centre_profile
    ON billing_profile_centre (billing_profile_id);

-- The profile a document was issued under; null for every document issued without one.
-- Deliberately no foreign key: number allocation locks the profile row, and the document is
-- inserted in a separate transaction that must not wait on that lock.
ALTER TABLE invoice ADD COLUMN IF NOT EXISTS billing_profile_id VARCHAR(255) NULL;

-- Every existing row is null here, so this build is one pass that stores nothing (as the
-- partial indexes of V782). Plain CREATE INDEX: Flyway runs this file in a transaction.
CREATE INDEX IF NOT EXISTS idx_invoice_billing_profile
    ON invoice (billing_profile_id)
    WHERE billing_profile_id IS NOT NULL;
