-- Students assigned one by one, alongside the course and batch targets.
CREATE TABLE IF NOT EXISTS survey_target_user (
    survey_id VARCHAR(36)  NOT NULL REFERENCES survey (id) ON DELETE CASCADE,
    user_id   VARCHAR(255) NOT NULL,
    PRIMARY KEY (survey_id, user_id)
);
