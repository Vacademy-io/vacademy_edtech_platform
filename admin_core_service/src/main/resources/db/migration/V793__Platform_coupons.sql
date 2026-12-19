-- Coupons for what the platform sells to institutes (product plans, product pages, the
-- one-time setup charge), managed by super admins. Not the institutes' own coupon system
-- for their learners (user_subscription coupons): that one is untouched.
CREATE TABLE IF NOT EXISTS platform_coupon (
    id                VARCHAR(36)   PRIMARY KEY,
    code              VARCHAR(40)   NOT NULL,
    description       VARCHAR(255),
    -- NULL = every product; else one product key (evalezy)
    product_key       VARCHAR(64),
    -- PERCENT (value 0-100) or FLAT (value in rupees, before GST)
    discount_type     VARCHAR(8)    NOT NULL,
    discount_value    NUMERIC(12,2) NOT NULL,
    applies_plans     BOOLEAN       NOT NULL DEFAULT TRUE,
    applies_pages     BOOLEAN       NOT NULL DEFAULT FALSE,
    applies_setup     BOOLEAN       NOT NULL DEFAULT FALSE,
    -- comma-separated website plan keys (starter,growth); NULL = every plan
    plan_keys         VARCHAR(500),
    -- the order (before discount and GST) must be at least this many rupees; NULL = no minimum
    min_order_inr     NUMERIC(12,2),
    -- redeemed at most this many times in all; NULL = no cap
    max_redemptions   INTEGER,
    once_per_account  BOOLEAN       NOT NULL DEFAULT TRUE,
    starts_at         TIMESTAMPTZ   NOT NULL,
    ends_at           TIMESTAMPTZ   NOT NULL,
    active            BOOLEAN       NOT NULL DEFAULT TRUE,
    created_by        VARCHAR(255),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_by        VARCHAR(255),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ck_platform_coupon_type CHECK (discount_type IN ('PERCENT', 'FLAT')),
    CONSTRAINT ck_platform_coupon_value CHECK (discount_value > 0
        AND (discount_type <> 'PERCENT' OR discount_value <= 100)),
    CONSTRAINT ck_platform_coupon_window CHECK (ends_at > starts_at),
    CONSTRAINT ck_platform_coupon_applies CHECK (applies_plans OR applies_pages OR applies_setup)
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_platform_coupon_code ON platform_coupon (upper(code));

-- One row per payment a coupon was used on. PENDING when the payment link is made, REDEEMED
-- when it is paid (only REDEEMED rows count against the caps), VOID when it is replaced.
CREATE TABLE IF NOT EXISTS platform_coupon_redemption (
    id                    VARCHAR(36)  PRIMARY KEY,
    coupon_id             VARCHAR(36)  NOT NULL REFERENCES platform_coupon (id),
    institute_id          VARCHAR(255) NOT NULL,
    platform_payment_id   VARCHAR(255),
    -- ai_subscription_charge.id for a plan payment: a new link for the same charge keeps the row
    charge_id             VARCHAR(36),
    discount_minor        BIGINT       NOT NULL,
    -- the part of discount_minor taken off the setup charge (the rest is off the plan or pages)
    setup_discount_minor  BIGINT       NOT NULL DEFAULT 0,
    status                VARCHAR(10)  NOT NULL DEFAULT 'PENDING',
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    redeemed_at           TIMESTAMPTZ,
    CONSTRAINT ck_platform_coupon_redemption_status CHECK (status IN ('PENDING', 'REDEEMED', 'VOID'))
);

CREATE INDEX IF NOT EXISTS idx_pcr_coupon_status ON platform_coupon_redemption (coupon_id, status);
CREATE INDEX IF NOT EXISTS idx_pcr_institute ON platform_coupon_redemption (institute_id, coupon_id);
CREATE INDEX IF NOT EXISTS idx_pcr_payment ON platform_coupon_redemption (platform_payment_id);
CREATE INDEX IF NOT EXISTS idx_pcr_charge ON platform_coupon_redemption (charge_id);
