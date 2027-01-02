-- Support sign-in: a named member of the support team meets the second step of a staff sign-in
-- with a code to their own work e-mail. New tables only; unused while the list is empty.
SET LOCAL lock_timeout = '5s';

-- One row per code asked for, also when the address is not listed (nothing is sent then).
-- dev_key = SHA-256 of the address. code_hash = SHA-256 of the challenge value and the code.
CREATE TABLE IF NOT EXISTS public.support_sign_in_code (
    id               varchar(36)  PRIMARY KEY,
    challenge_id     varchar(36)  NOT NULL,
    target_user_id   varchar(255) NOT NULL,
    dev_key          char(64)     NOT NULL,
    code_hash        char(64)     NOT NULL,
    created_at       timestamptz  NOT NULL DEFAULT now(),
    expires_at       timestamptz  NOT NULL,
    used_at          timestamptz  NULL,
    failed_attempts  int          NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_support_code_challenge ON public.support_sign_in_code (challenge_id, created_at);
CREATE INDEX IF NOT EXISTS idx_support_code_dev ON public.support_sign_in_code (dev_key, created_at);
CREATE INDEX IF NOT EXISTS idx_support_code_target ON public.support_sign_in_code (target_user_id, created_at);

-- What one right code opens. pass_hash = SHA-256 of the value the browser keeps.
CREATE TABLE IF NOT EXISTS public.support_sign_in_pass (
    id             varchar(36)  PRIMARY KEY,
    pass_hash      char(64)     NOT NULL,
    dev_email      varchar(320) NOT NULL,
    dev_key        char(64)     NOT NULL,
    max_accounts   int          NOT NULL,
    created_at     timestamptz  NOT NULL DEFAULT now(),
    expires_at     timestamptz  NOT NULL,
    revoked_at     timestamptz  NULL,
    revoked_by     varchar(255) NULL,
    revoke_reason  text         NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_support_pass_hash ON public.support_sign_in_pass (pass_hash);
CREATE INDEX IF NOT EXISTS idx_support_pass_expiry ON public.support_sign_in_pass (expires_at);

-- Every support sign-in, kept. outcome: STARTED (written before any token exists), SIGNED_IN,
-- NOT_FINISHED. Accounts used by a pass = distinct targets whose outcome is not NOT_FINISHED.
CREATE TABLE IF NOT EXISTS public.support_sign_in_use (
    id              varchar(36)  PRIMARY KEY,
    pass_id         varchar(36)  NOT NULL REFERENCES public.support_sign_in_pass (id),
    target_user_id  varchar(255) NOT NULL,
    institute_id    varchar(255) NULL,
    route           varchar(32)  NOT NULL,
    client_name     varchar(255) NULL,
    reason          text         NOT NULL,
    ip              varchar(64)  NULL,
    user_agent      varchar(400) NULL,
    outcome         varchar(16)  NOT NULL,
    created_at      timestamptz  NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_support_use_pass ON public.support_sign_in_use (pass_id, target_user_id);
CREATE INDEX IF NOT EXISTS idx_support_use_created ON public.support_sign_in_use (created_at);
CREATE INDEX IF NOT EXISTS idx_support_use_institute ON public.support_sign_in_use (institute_id, created_at);
CREATE INDEX IF NOT EXISTS idx_support_use_target ON public.support_sign_in_use (target_user_id, created_at);
