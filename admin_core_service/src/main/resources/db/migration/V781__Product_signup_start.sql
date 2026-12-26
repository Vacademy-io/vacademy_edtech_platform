-- A product sign-up the visitor started: what they typed on the first screen (name, phone,
-- institute) with the email a code was sent to. Kept apart from the CRM lead lists on purpose:
-- a lead gets a user record for its email, and sign-up refuses an email that already has one,
-- so a lead made here would lock the person out of finishing. The team is alerted once about a
-- start that is not finished (alerted_at); completed_at is set when the sign-up goes through.
CREATE TABLE IF NOT EXISTS product_signup_start (
    id              VARCHAR(36)  PRIMARY KEY,
    product_key     VARCHAR(64)  NOT NULL,
    email           VARCHAR(255) NOT NULL,
    full_name       VARCHAR(255),
    phone           VARCHAR(32),
    institute_name  VARCHAR(255),
    country         VARCHAR(80),
    plan            VARCHAR(64),
    source          VARCHAR(191),
    utm_source      VARCHAR(191),
    utm_medium      VARCHAR(191),
    utm_campaign    VARCHAR(191),
    utm_content     VARCHAR(191),
    utm_term        VARCHAR(191),
    started_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    completed_at    TIMESTAMPTZ,
    alerted_at      TIMESTAMPTZ
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_product_signup_start_email
    ON product_signup_start (product_key, lower(email));

CREATE INDEX IF NOT EXISTS idx_product_signup_start_pending
    ON product_signup_start (started_at)
    WHERE completed_at IS NULL AND alerted_at IS NULL;
