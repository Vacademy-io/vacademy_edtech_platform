-- Survey module: a form builder and a response store, separate from assessments.
--
-- Identity: survey_response never holds who answered when the survey is anonymous (user_id is
-- NULL). "Who has answered" lives only in survey_participation, which carries no answer and no
-- response id, so the two cannot be joined. Both keep a date, not a timestamp, so the order of
-- two rows cannot be used to pair them either.

CREATE TABLE IF NOT EXISTS survey (
    id                VARCHAR(36)  PRIMARY KEY,
    institute_id      VARCHAR(255) NOT NULL,
    title             VARCHAR(500) NOT NULL,
    description       TEXT,
    thank_you_message TEXT,
    status            VARCHAR(16)  NOT NULL DEFAULT 'DRAFT',      -- DRAFT | PUBLISHED | CLOSED
    anonymous         BOOLEAN      NOT NULL DEFAULT FALSE,
    min_group_size    INTEGER      NOT NULL DEFAULT 5,            -- smallest group an anonymous survey reports on
    allow_learners    BOOLEAN      NOT NULL DEFAULT TRUE,
    allow_staff       BOOLEAN      NOT NULL DEFAULT FALSE,
    allow_public      BOOLEAN      NOT NULL DEFAULT FALSE,
    public_slug       VARCHAR(64)  UNIQUE,                        -- the public link, set when allow_public
    allow_multiple    BOOLEAN      NOT NULL DEFAULT FALSE,
    starts_at         TIMESTAMP,
    ends_at           TIMESTAMP,
    created_by        VARCHAR(255),
    created_at        TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at        TIMESTAMP    NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_survey_institute ON survey (institute_id, status);

-- Learners are limited to these courses (package) and batches (package_session) when any row exists
-- in either table; none = every learner of the institute. A learner counts if enrolled in any of them.
CREATE TABLE IF NOT EXISTS survey_target_course (
    survey_id  VARCHAR(36)  NOT NULL REFERENCES survey (id) ON DELETE CASCADE,
    package_id VARCHAR(255) NOT NULL,
    PRIMARY KEY (survey_id, package_id)
);

CREATE TABLE IF NOT EXISTS survey_target_batch (
    survey_id          VARCHAR(36)  NOT NULL REFERENCES survey (id) ON DELETE CASCADE,
    package_session_id VARCHAR(255) NOT NULL,
    PRIMARY KEY (survey_id, package_session_id)
);

CREATE TABLE IF NOT EXISTS survey_section (
    id          VARCHAR(36)  PRIMARY KEY,
    survey_id   VARCHAR(36)  NOT NULL REFERENCES survey (id) ON DELETE CASCADE,
    position    INTEGER      NOT NULL,
    title       VARCHAR(500) NOT NULL,
    description TEXT
);
CREATE INDEX IF NOT EXISTS ix_survey_section_survey ON survey_section (survey_id, position);

-- type: SINGLE_CHOICE | MULTI_CHOICE | DROPDOWN | RATING | SCALE | SHORT_TEXT | LONG_TEXT | DATE
-- RATING questions that sit next to each other with the same options are drawn as one grid.
CREATE TABLE IF NOT EXISTS survey_question (
    id              VARCHAR(36)  PRIMARY KEY,
    survey_id       VARCHAR(36)  NOT NULL REFERENCES survey (id) ON DELETE CASCADE,
    section_id      VARCHAR(36)  NOT NULL REFERENCES survey_section (id) ON DELETE CASCADE,
    position        INTEGER      NOT NULL,
    type            VARCHAR(16)  NOT NULL,
    title           TEXT         NOT NULL,
    help_text       TEXT,
    required        BOOLEAN      NOT NULL DEFAULT FALSE,
    min_select      INTEGER,
    max_select      INTEGER,
    scale_min       INTEGER,
    scale_max       INTEGER,
    scale_min_label VARCHAR(200),
    scale_max_label VARCHAR(200),
    reverse_scored  BOOLEAN      NOT NULL DEFAULT FALSE,
    breakdown       BOOLEAN      NOT NULL DEFAULT FALSE           -- results can be split by this question's options
);
CREATE INDEX IF NOT EXISTS ix_survey_question_section ON survey_question (section_id, position);
CREATE INDEX IF NOT EXISTS ix_survey_question_survey ON survey_question (survey_id);

-- score: the number a RATING option counts as in averages; NULL (for example "Not applicable") is left out.
CREATE TABLE IF NOT EXISTS survey_option (
    id          VARCHAR(36)  PRIMARY KEY,
    survey_id   VARCHAR(36)  NOT NULL REFERENCES survey (id) ON DELETE CASCADE,
    question_id VARCHAR(36)  NOT NULL REFERENCES survey_question (id) ON DELETE CASCADE,
    position    INTEGER      NOT NULL,
    label       VARCHAR(500) NOT NULL,
    score       INTEGER
);
CREATE INDEX IF NOT EXISTS ix_survey_option_question ON survey_option (question_id, position);

CREATE TABLE IF NOT EXISTS survey_response (
    id              VARCHAR(36)  PRIMARY KEY,
    survey_id       VARCHAR(36)  NOT NULL REFERENCES survey (id) ON DELETE CASCADE,
    institute_id    VARCHAR(255) NOT NULL,
    respondent_kind VARCHAR(16)  NOT NULL,                        -- LEARNER | STAFF | PUBLIC
    user_id         VARCHAR(255),                                 -- NULL for an anonymous survey and for the public link
    submitted_on    DATE         NOT NULL DEFAULT CURRENT_DATE
);
CREATE INDEX IF NOT EXISTS ix_survey_response_survey ON survey_response (survey_id);

CREATE TABLE IF NOT EXISTS survey_answer (
    id           VARCHAR(36) PRIMARY KEY,
    response_id  VARCHAR(36) NOT NULL REFERENCES survey_response (id) ON DELETE CASCADE,
    survey_id    VARCHAR(36) NOT NULL,
    question_id  VARCHAR(36) NOT NULL,
    text_value   TEXT,
    number_value NUMERIC
);
CREATE INDEX IF NOT EXISTS ix_survey_answer_response ON survey_answer (response_id);
CREATE INDEX IF NOT EXISTS ix_survey_answer_question ON survey_answer (survey_id, question_id);

CREATE TABLE IF NOT EXISTS survey_answer_choice (
    response_id VARCHAR(36) NOT NULL REFERENCES survey_response (id) ON DELETE CASCADE,
    survey_id   VARCHAR(36) NOT NULL,
    question_id VARCHAR(36) NOT NULL,
    option_id   VARCHAR(36) NOT NULL,
    PRIMARY KEY (response_id, question_id, option_id)
);
CREATE INDEX IF NOT EXISTS ix_survey_choice_question ON survey_answer_choice (survey_id, question_id, option_id);

-- Who has answered, for "once only" and the learner's "Submitted" tick. Never joined to a response.
CREATE TABLE IF NOT EXISTS survey_participation (
    survey_id    VARCHAR(36)  NOT NULL REFERENCES survey (id) ON DELETE CASCADE,
    user_id      VARCHAR(255) NOT NULL,
    submitted_on DATE         NOT NULL DEFAULT CURRENT_DATE,
    PRIMARY KEY (survey_id, user_id)
);
