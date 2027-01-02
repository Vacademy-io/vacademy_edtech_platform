-- Room for the encrypted form of a long value. Only the length limit changes, so the table is not
-- rewritten. Gives up instead of queueing behind a long transaction and holding up sign-ins.
SET LOCAL lock_timeout = '5s';
ALTER TABLE users ALTER COLUMN password_hash TYPE varchar(1024);
