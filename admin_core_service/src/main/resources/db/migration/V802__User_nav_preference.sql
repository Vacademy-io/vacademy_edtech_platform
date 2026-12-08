-- A staff member's own left-menu choices ("Hide for me" on a rail group or tab),
-- per institute. Only hides on top of what their role shows; deleting the row
-- (Reset) returns them to the role's institute default.
CREATE TABLE IF NOT EXISTS user_nav_preference (
    user_id           VARCHAR(255) NOT NULL,
    institute_id      VARCHAR(255) NOT NULL,
    hidden_group_ids  TEXT         NOT NULL DEFAULT '',
    hidden_tab_ids    TEXT         NOT NULL DEFAULT '',
    updated_at        TIMESTAMP    NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, institute_id)
);
