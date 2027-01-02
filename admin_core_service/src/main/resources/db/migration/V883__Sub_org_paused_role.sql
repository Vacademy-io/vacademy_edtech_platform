-- Login roles at the parent institute that were switched off because the person's last
-- sub-org access ended. Kept so that giving the access back restores exactly the roles
-- this rule paused, and never one an admin paused by hand.
CREATE TABLE IF NOT EXISTS sub_org_paused_role (
    id           VARCHAR(255) PRIMARY KEY,
    user_id      VARCHAR(255) NOT NULL,
    institute_id VARCHAR(255) NOT NULL,
    sub_org_id   VARCHAR(255) NOT NULL,
    role_name    VARCHAR(255) NOT NULL,
    reason       VARCHAR(64),
    paused_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    restored_at  TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_sub_org_paused_role_user
    ON sub_org_paused_role (user_id, institute_id);

-- Login roles at the parent institute that were first given by adding the person to a sub-org's
-- team. Such a role stops with the access; one the person already had does not.
CREATE TABLE IF NOT EXISTS sub_org_granted_role (
    id           VARCHAR(255) PRIMARY KEY,
    user_id      VARCHAR(255) NOT NULL,
    institute_id VARCHAR(255) NOT NULL,
    sub_org_id   VARCHAR(255) NOT NULL,
    role_name    VARCHAR(255) NOT NULL,
    granted_at   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_sub_org_granted_role_user
    ON sub_org_granted_role (user_id, institute_id);
