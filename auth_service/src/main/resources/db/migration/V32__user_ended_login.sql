-- Single logins that were ended before they ran out: "Log out", or the device-limit popup.
-- login_key names the access token among that user's own (LoginCutoff.key). A row is only needed
-- until the token itself runs out.
CREATE TABLE IF NOT EXISTS public.user_ended_login (
    user_id     varchar(255) NOT NULL,
    login_key   varchar(16)  NOT NULL,
    reason      varchar(32)  NOT NULL,
    ended_at    timestamptz  NOT NULL DEFAULT now(),
    expires_at  timestamptz  NOT NULL,
    PRIMARY KEY (user_id, login_key)
);
