-- An intake: a session (or just a name, when next year's batches do not exist yet) that is taking new people.
CREATE TABLE IF NOT EXISTS intake (
    id                 VARCHAR(255) PRIMARY KEY,
    institute_id       VARCHAR(255) NOT NULL,
    name               VARCHAR(255) NOT NULL,
    session_id         VARCHAR(255),
    sub_org_id         VARCHAR(255),
    opens_on           DATE,
    closes_on          DATE,
    status             VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    created_by_user_id VARCHAR(255),
    created_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_intake_institute ON intake (institute_id, status);

-- What people can join in an intake: a course and level, with its seats.
CREATE TABLE IF NOT EXISTS intake_programme (
    id            VARCHAR(255) PRIMARY KEY,
    intake_id     VARCHAR(255) NOT NULL REFERENCES intake (id) ON DELETE CASCADE,
    package_id    VARCHAR(255) NOT NULL,
    level_id      VARCHAR(255) NOT NULL,
    seats         INTEGER,
    display_order INTEGER      NOT NULL DEFAULT 0,
    status        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    CONSTRAINT uq_intake_programme UNIQUE (intake_id, package_id, level_id)
);

-- Which intake a lead list collects for. Kept beside the list, not in its setting JSON, which a list edit rewrites whole.
CREATE TABLE IF NOT EXISTS lead_list_intake (
    audience_id   VARCHAR(255) PRIMARY KEY,
    intake_id     VARCHAR(255) NOT NULL REFERENCES intake (id) ON DELETE CASCADE,
    ask_visitor   BOOLEAN      NOT NULL DEFAULT FALSE,
    max_choices   INTEGER      NOT NULL DEFAULT 1,
    programme_ids TEXT,
    updated_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_lead_list_intake_intake ON lead_list_intake (intake_id);

-- What a lead asked about. Keyed by the lead, so merging or moving a person carries it along.
-- programme_id is null when only the intake is known ("2027-28, class not decided").
CREATE TABLE IF NOT EXISTS lead_interest (
    id                 VARCHAR(255) PRIMARY KEY,
    response_id        VARCHAR(255) NOT NULL REFERENCES audience_response (id) ON DELETE CASCADE,
    institute_id       VARCHAR(255) NOT NULL,
    intake_id          VARCHAR(255) NOT NULL REFERENCES intake (id) ON DELETE CASCADE,
    programme_id       VARCHAR(255) REFERENCES intake_programme (id) ON DELETE CASCADE,
    preference         INTEGER      NOT NULL DEFAULT 1,
    created_by_user_id VARCHAR(255),
    created_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_lead_interest_programme ON lead_interest (response_id, programme_id)
    WHERE programme_id IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uq_lead_interest_undecided ON lead_interest (response_id)
    WHERE programme_id IS NULL;
CREATE INDEX IF NOT EXISTS idx_lead_interest_intake ON lead_interest (intake_id, programme_id);
CREATE INDEX IF NOT EXISTS idx_lead_interest_programme ON lead_interest (programme_id);
