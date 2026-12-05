-- Rows switched off when a parent admin marks a sub-org INACTIVE, with the status each
-- row had before. Activating the sub-org restores exactly these rows (and only those
-- still in the status the deactivation set), then deletes them from here.
-- entity_type: SSIGM | FSPSSM | STUDENT_SUB_ORG | ENROLL_INVITE
CREATE TABLE IF NOT EXISTS sub_org_deactivated_row (
    id              VARCHAR(255) PRIMARY KEY,
    sub_org_id      VARCHAR(255) NOT NULL,
    institute_id    VARCHAR(255) NOT NULL,
    entity_type     VARCHAR(32)  NOT NULL,
    row_id          VARCHAR(255) NOT NULL,
    previous_status VARCHAR(64),
    created_at      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_sub_org_deactivated_row_sub_org
    ON sub_org_deactivated_row (sub_org_id, institute_id, entity_type);
