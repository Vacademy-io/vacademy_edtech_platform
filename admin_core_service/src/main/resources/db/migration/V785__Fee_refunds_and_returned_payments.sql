-- Fee refunds and returned payments. Opt-in (FEE_CONTROL_SETTING.refunds): an institute that
-- has not turned it on never gets a row here and its payments behave exactly as before.
--
-- One new table. Nothing is filled here and no existing table changes.

-- One row per refund of a recorded payment (kind REFUND: requested, decided, then completed
-- when the money has been returned) or per returned payment (kind BOUNCE: an instrument that
-- did not clear, recorded in one step). amount is what goes back out of the payment;
-- reopen_json names the bills that become due again and by how much.
CREATE TABLE IF NOT EXISTS fee_refund (
    id                   VARCHAR(255)   NOT NULL,
    institute_id         VARCHAR(255)   NOT NULL,
    sub_org_id           VARCHAR(255),
    user_id              VARCHAR(255)   NOT NULL,
    payment_log_id       VARCHAR(255)   NOT NULL,
    kind                 VARCHAR(20)    NOT NULL,
    amount               NUMERIC(19, 2) NOT NULL,
    currency             VARCHAR(10),
    status               VARCHAR(20)    NOT NULL,
    reason               TEXT,
    reopen_json          TEXT,
    refund_mode          VARCHAR(50),
    refund_reference     VARCHAR(255),
    refund_date          DATE,
    bounce_charge_due_id VARCHAR(255),
    requested_by         VARCHAR(255),
    decided_by           VARCHAR(255),
    decided_at           TIMESTAMP,
    decision_note        TEXT,
    completed_by         VARCHAR(255),
    completed_at         TIMESTAMP,
    created_at           TIMESTAMP      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at           TIMESTAMP      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fee_refund_pkey PRIMARY KEY (id),
    CONSTRAINT fee_refund_kind_check CHECK (kind IN ('REFUND', 'BOUNCE')),
    CONSTRAINT fee_refund_status_check CHECK (status IN ('REQUESTED', 'APPROVED', 'REJECTED', 'COMPLETED')),
    CONSTRAINT fee_refund_amount_check CHECK (amount > 0)
);

-- What a payment has had refunded or returned, and whether a request is open on it.
CREATE INDEX IF NOT EXISTS idx_fee_refund_payment
    ON fee_refund (payment_log_id);

-- Lists for the people who decide and complete, newest first.
CREATE INDEX IF NOT EXISTS idx_fee_refund_institute_status
    ON fee_refund (institute_id, status, created_at DESC);

-- Money returned on a day, by centre.
CREATE INDEX IF NOT EXISTS idx_fee_refund_institute_date
    ON fee_refund (institute_id, refund_date)
    WHERE status = 'COMPLETED';
