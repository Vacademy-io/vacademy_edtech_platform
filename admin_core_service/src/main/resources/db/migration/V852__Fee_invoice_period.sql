-- Invoices raised ahead of a membership's due date (FEE_REMINDER_SETTING.invoice_days_before).
-- One row per membership and billing period; the unique key stops two pods raising the same
-- month twice. Off for every institute until the setting is saved.
CREATE TABLE IF NOT EXISTS fee_invoice_period (
    id            VARCHAR(255) PRIMARY KEY,
    institute_id  VARCHAR(255) NOT NULL,
    user_id       VARCHAR(255) NOT NULL,
    user_plan_id  VARCHAR(255) NOT NULL,
    due_date      DATE         NOT NULL,
    invoice_id    VARCHAR(255),
    created_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_fee_invoice_period UNIQUE (user_plan_id, due_date)
);

CREATE INDEX IF NOT EXISTS idx_fee_invoice_period_institute ON fee_invoice_period (institute_id, due_date);
CREATE INDEX IF NOT EXISTS idx_fee_invoice_period_invoice ON fee_invoice_period (invoice_id);
