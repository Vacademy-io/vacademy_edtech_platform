-- Fee controls: a period lock and a day close for hand-recorded fee payments. Both are opt-in:
-- an institute with no row in these tables (and no FEE_CONTROL_SETTING) keeps recording,
-- voiding and deleting payments exactly as before.
--
-- Two new tables. Nothing is filled here and no existing table changes.

-- A period lock: payments dated on or before locked_through are closed to change. A lock is in
-- force while released_at is null; an institute's lock is its latest one in force.
CREATE TABLE IF NOT EXISTS fee_period_lock (
    id                  VARCHAR(255) NOT NULL,
    institute_id        VARCHAR(255) NOT NULL,
    locked_through      DATE         NOT NULL,
    note                TEXT,
    locked_by_user_id   VARCHAR(255),
    created_at          TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    released_at         TIMESTAMP,
    released_by_user_id VARCHAR(255),
    CONSTRAINT fee_period_lock_pkey PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_fee_period_lock_institute
    ON fee_period_lock (institute_id, created_at DESC);

-- The lookup every guarded write makes: the lock in force for one institute.
CREATE INDEX IF NOT EXISTS idx_fee_period_lock_in_force
    ON fee_period_lock (institute_id, locked_through)
    WHERE released_at IS NULL;

-- A day close: the day's hand-recorded collection of one centre (sub_org_id null = the
-- institute itself), as computed when it was closed, next to the cash that was counted.
CREATE TABLE IF NOT EXISTS fee_day_close (
    id                  VARCHAR(255)   NOT NULL,
    institute_id        VARCHAR(255)   NOT NULL,
    sub_org_id          VARCHAR(255),
    business_date       DATE           NOT NULL,
    status              VARCHAR(20)    NOT NULL DEFAULT 'CLOSED',
    expected_json       TEXT,
    expected_cash       NUMERIC(19, 2) NOT NULL DEFAULT 0,
    counted_cash        NUMERIC(19, 2),
    variance            NUMERIC(19, 2),
    deposit_amount      NUMERIC(19, 2),
    deposit_reference   VARCHAR(255),
    note                TEXT,
    closed_by_user_id   VARCHAR(255),
    closed_at           TIMESTAMP      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    reopened_by_user_id VARCHAR(255),
    reopened_at         TIMESTAMP,
    reopen_reason       TEXT,
    CONSTRAINT fee_day_close_pkey PRIMARY KEY (id)
);

-- A day is closed at most once per centre; a reopened close stays as history.
CREATE UNIQUE INDEX IF NOT EXISTS uq_fee_day_close_closed
    ON fee_day_close (institute_id, COALESCE(sub_org_id, ''), business_date)
    WHERE status = 'CLOSED';

CREATE INDEX IF NOT EXISTS idx_fee_day_close_institute_date
    ON fee_day_close (institute_id, business_date);
