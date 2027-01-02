-- A learner's review queue: questions they got wrong and flashcards they are
-- still learning, each brought back on a widening schedule (1, 3, 7, 16, 35
-- days). Private to the learner. One card per (learner, slide, question key),
-- so answering the same question again updates the card instead of adding one.
CREATE TABLE IF NOT EXISTS learner_review_card (
    id                  VARCHAR(36)  PRIMARY KEY,
    user_id             VARCHAR(255) NOT NULL,
    institute_id        VARCHAR(255) NOT NULL,
    course_id           VARCHAR(255),
    package_session_id  VARCHAR(255),
    chapter_id          VARCHAR(255),
    chapter_name        VARCHAR(500),
    course_name         VARCHAR(500),
    slide_id            VARCHAR(255) NOT NULL,
    slide_title         VARCHAR(500),
    source_key          VARCHAR(255) NOT NULL,
    kind                VARCHAR(20)  NOT NULL,
    front               TEXT         NOT NULL,
    back                TEXT,
    options_json        TEXT,
    correct_index       INTEGER,
    review_stage        INTEGER      NOT NULL DEFAULT 0,
    next_review_at      TIMESTAMPTZ,
    last_reviewed_at    TIMESTAMPTZ,
    times_correct       INTEGER      NOT NULL DEFAULT 0,
    times_wrong         INTEGER      NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_learner_review_card_key
    ON learner_review_card (user_id, slide_id, source_key);
CREATE INDEX IF NOT EXISTS idx_learner_review_card_due
    ON learner_review_card (user_id, institute_id, next_review_at);
CREATE INDEX IF NOT EXISTS idx_learner_review_card_course
    ON learner_review_card (user_id, course_id);
