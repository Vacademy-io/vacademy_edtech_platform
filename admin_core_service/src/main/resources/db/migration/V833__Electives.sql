-- Electives: subjects of a batch that each student chooses, in groups such as
-- "Third language: choose 1 of Sanskrit, French". A subject in no group is taken by everyone.

CREATE TABLE IF NOT EXISTS batch_elective_group (
    id                 VARCHAR(255) PRIMARY KEY,
    institute_id       VARCHAR(255) NOT NULL,
    package_session_id VARCHAR(255) NOT NULL,
    name               VARCHAR(255) NOT NULL,
    choose_count       INTEGER      NOT NULL DEFAULT 1,
    created_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_batch_elective_group_batch ON batch_elective_group (package_session_id);

CREATE TABLE IF NOT EXISTS batch_elective_subject (
    id         VARCHAR(255) PRIMARY KEY,
    group_id   VARCHAR(255) NOT NULL REFERENCES batch_elective_group (id) ON DELETE CASCADE,
    subject_id VARCHAR(255) NOT NULL,
    CONSTRAINT uq_batch_elective_subject UNIQUE (group_id, subject_id)
);

-- What one student chose. No row for a group = not chosen yet, and they still see all of its subjects.
CREATE TABLE IF NOT EXISTS learner_elective (
    id                 VARCHAR(255) PRIMARY KEY,
    group_id           VARCHAR(255) NOT NULL REFERENCES batch_elective_group (id) ON DELETE CASCADE,
    package_session_id VARCHAR(255) NOT NULL,
    user_id            VARCHAR(255) NOT NULL,
    subject_id         VARCHAR(255) NOT NULL,
    chosen_by_user_id  VARCHAR(255),
    created_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_learner_elective UNIQUE (group_id, user_id, subject_id)
);
CREATE INDEX IF NOT EXISTS idx_learner_elective_user ON learner_elective (user_id, package_session_id);
