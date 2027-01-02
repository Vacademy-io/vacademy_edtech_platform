-- Spreadsheet & Written Response question slide: the learner's answer that is not submitted
-- yet, saved while they type, so a reload, another browser or another device does not lose it.
-- One row per learner and slide. Submitting the answer removes it.
-- client_saved_at is the browser time of the edit (the learner app compares it with its own
-- copy). updated_at is the database time, compared with the submission rows.

CREATE TABLE IF NOT EXISTS cbe_slide_draft (
    user_id          VARCHAR(255) NOT NULL,
    slide_id         VARCHAR(255) NOT NULL,
    answer_json      TEXT         NOT NULL,
    client_saved_at  BIGINT       NOT NULL,
    updated_at       TIMESTAMP    NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, slide_id)
);
