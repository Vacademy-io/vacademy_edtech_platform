-- The first day a learner attends classes of a batch, when staff set one later than the
-- enrolment. No row = classes show from the enrolment, as before. Only live classes wait for
-- it: course material, recordings, fees and access dates do not read this table.
CREATE TABLE IF NOT EXISTS learner_class_start (
    user_id            VARCHAR(255) NOT NULL,
    package_session_id VARCHAR(255) NOT NULL,
    institute_id       VARCHAR(255) NOT NULL,
    start_date         DATE         NOT NULL,
    set_by_user_id     VARCHAR(255),
    set_by_name        VARCHAR(255),
    updated_at         TIMESTAMP    NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, package_session_id)
);
CREATE INDEX IF NOT EXISTS ix_learner_class_start_batch ON learner_class_start (package_session_id, start_date);
