-- Year review: one finished record per institute and per learner, worked out once outside the
-- app and only read here. Nothing is shown to anyone until an institute's row says so:
--   admin_visible   the institute's admins see the review on their dashboard
--   learner_on      its learners see their own story, between learner_from and learner_until
-- payload_json, theme_json, sample_json and story_json are written by the one-time run. Their
-- shapes: src/components/year-review/year-review.ts (learner app) and
-- src/routes/year-review/-services/year-review.ts (admin app).

CREATE TABLE IF NOT EXISTS year_review_institute (
    institute_id     VARCHAR(255)             NOT NULL,
    review_year      INTEGER                  NOT NULL,
    payload_json     TEXT                     NOT NULL,
    theme_json       TEXT                     NOT NULL,
    sample_json      TEXT,
    admin_visible    BOOLEAN                  NOT NULL DEFAULT FALSE,
    learner_on       BOOLEAN                  NOT NULL DEFAULT FALSE,
    learner_from     TIMESTAMP WITH TIME ZONE,
    learner_until    TIMESTAMP WITH TIME ZONE,
    closing_message  VARCHAR(240),
    changed_by       VARCHAR(255),
    changed_at       TIMESTAMP WITH TIME ZONE,
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (institute_id, review_year)
);

CREATE TABLE IF NOT EXISTS year_review_learner (
    institute_id     VARCHAR(255)             NOT NULL,
    review_year      INTEGER                  NOT NULL,
    user_id          VARCHAR(255)             NOT NULL,
    story_json       TEXT                     NOT NULL,
    first_opened_at  TIMESTAMP WITH TIME ZONE,
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (institute_id, review_year, user_id)
);
