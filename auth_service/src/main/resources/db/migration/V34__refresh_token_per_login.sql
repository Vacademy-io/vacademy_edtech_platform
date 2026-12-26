-- Lets a user hold one refresh token per signed-in device instead of one in all.
-- login_key names the login (also carried by its access tokens); previous_token is the one that
-- was just replaced, still accepted so a lost answer or a second tab does not end the login.
SET LOCAL lock_timeout = '5s';
ALTER TABLE refresh_token ADD COLUMN IF NOT EXISTS login_key varchar(16);
ALTER TABLE refresh_token ADD COLUMN IF NOT EXISTS previous_token varchar(1024);
ALTER TABLE refresh_token ALTER COLUMN token TYPE varchar(1024);
DO $$
DECLARE c record;
BEGIN
    FOR c IN SELECT con.conname FROM pg_constraint con
             JOIN pg_attribute a ON a.attrelid = con.conrelid AND a.attnum = con.conkey[1]
             WHERE con.conrelid = 'refresh_token'::regclass AND con.contype = 'u'
               AND array_length(con.conkey, 1) = 1 AND a.attname = 'user_id'
    LOOP
        EXECUTE format('ALTER TABLE refresh_token DROP CONSTRAINT %I', c.conname);
    END LOOP;
END $$;
CREATE INDEX IF NOT EXISTS idx_refresh_token_previous ON refresh_token (previous_token) WHERE previous_token IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_refresh_token_login_key ON refresh_token (login_key) WHERE login_key IS NOT NULL;
