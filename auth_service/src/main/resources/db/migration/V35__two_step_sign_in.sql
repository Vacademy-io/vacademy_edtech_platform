-- Two-step sign-in for staff (security.two-step.mode). Nothing reads these tables while the mode
-- is off. Secrets are never stored in the clear: challenges, remembered devices and recovery codes
-- are kept as SHA-256 hashes, the authenticator secret is AES-GCM encrypted.
SET LOCAL lock_timeout = '5s';

-- How the step was met for each login. NULL = issued before this column existed.
ALTER TABLE refresh_token ADD COLUMN IF NOT EXISTS second_step varchar(16);

-- One row per user who has set up an authenticator app or been held after wrong answers.
CREATE TABLE IF NOT EXISTS public.user_second_step (
    user_id             varchar(255) PRIMARY KEY,
    totp_secret_enc     text         NULL,
    totp_enabled_at     timestamptz  NULL,
    totp_last_step      bigint       NULL,
    totp_pending_enc    text         NULL,
    totp_pending_at     timestamptz  NULL,
    held_until          timestamptz  NULL,
    updated_at          timestamptz  NOT NULL DEFAULT now()
);

-- Single-use recovery codes: salted SHA-256 of the code.
CREATE TABLE IF NOT EXISTS public.user_recovery_code (
    id          varchar(36)  PRIMARY KEY,
    user_id     varchar(255) NOT NULL,
    salt        varchar(64)  NOT NULL,
    code_hash   char(64)     NOT NULL,
    created_at  timestamptz  NOT NULL DEFAULT now(),
    used_at     timestamptz  NULL
);
CREATE INDEX IF NOT EXISTS idx_user_recovery_code_user ON public.user_recovery_code (user_id) WHERE used_at IS NULL;

-- A sign-in waiting for its second step. challenge_hash = SHA-256 of the value the client holds.
CREATE TABLE IF NOT EXISTS public.sign_in_challenge (
    id               varchar(36)  PRIMARY KEY,
    challenge_hash   char(64)     NOT NULL,
    user_id          varchar(255) NOT NULL,
    resume_kind      varchar(32)  NOT NULL,
    context_json     text         NULL,
    created_at       timestamptz  NOT NULL DEFAULT now(),
    expires_at       timestamptz  NOT NULL,
    used_at          timestamptz  NULL,
    failed_attempts  int          NOT NULL DEFAULT 0,
    send_count       int          NOT NULL DEFAULT 0,
    last_sent_at     timestamptz  NULL,
    sent_channels    varchar(64)  NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_sign_in_challenge_hash ON public.sign_in_challenge (challenge_hash);
CREATE INDEX IF NOT EXISTS idx_sign_in_challenge_expiry ON public.sign_in_challenge (expires_at);

-- A browser or app the user chose to remember after the step. Fixed 30-day life.
CREATE TABLE IF NOT EXISTS public.trusted_device (
    id            varchar(36)  PRIMARY KEY,
    user_id       varchar(255) NOT NULL,
    token_hash    char(64)     NOT NULL,
    login_key     varchar(16)  NULL,
    label         varchar(128) NULL,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    expires_at    timestamptz  NOT NULL,
    last_used_at  timestamptz  NULL,
    revoked_at    timestamptz  NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_trusted_device_hash ON public.trusted_device (token_hash);
CREATE INDEX IF NOT EXISTS idx_trusted_device_user ON public.trusted_device (user_id);

-- A short, platform-approved pause of the step for one institute's staff.
CREATE TABLE IF NOT EXISTS public.institute_second_step_pause (
    institute_id  varchar(255) PRIMARY KEY,
    paused_until  timestamptz  NOT NULL,
    reason        text         NOT NULL,
    paused_by     varchar(255) NOT NULL,
    created_at    timestamptz  NOT NULL DEFAULT now()
);

-- Every step event that matters later: sends and wrong answers (counted for limits), resets, pauses.
CREATE TABLE IF NOT EXISTS public.second_step_audit (
    id             varchar(36)  PRIMARY KEY,
    user_id        varchar(255) NULL,
    actor_user_id  varchar(255) NULL,
    institute_id   varchar(255) NULL,
    event          varchar(32)  NOT NULL,
    reason         text         NULL,
    created_at     timestamptz  NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_second_step_audit_user_event ON public.second_step_audit (user_id, event, created_at);
