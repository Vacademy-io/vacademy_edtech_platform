-- Logins that were ended before they ran out: a password change, or "log out everywhere".
-- An access token issued before valid_after is no longer accepted for this user. kept_login is
-- the SHA-256 of the one token that stays valid (the device the user made the change from).
-- No row = nothing was ended.
CREATE TABLE IF NOT EXISTS public.user_login_cutoff (
    user_id      varchar(255) PRIMARY KEY,
    valid_after  timestamptz  NOT NULL,
    kept_login   char(64)     NULL,
    reason       varchar(32)  NOT NULL,
    ended_by     varchar(255) NULL,
    updated_at   timestamptz  NOT NULL DEFAULT now()
);
