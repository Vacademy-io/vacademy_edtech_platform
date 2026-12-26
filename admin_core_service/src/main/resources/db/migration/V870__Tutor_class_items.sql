-- Group AI class: things for the AI teacher to do that are written on the schedule
-- screen itself, with no course behind them.
--   topic   a brief ("introduce the course, 40 minutes"), optional notes; the service
--           writes an outline and prepares one short lesson per part
--   quiz    questions typed or pasted by staff
-- Each prepared part is an ordinary teaching plan whose slide id is
-- 'class:<item id>:<part number>' (no row in `slide`). A class refers to an item from
-- tutor_class_setup.options_json -> 'agenda'.
-- Model: ai_service/app/models/tutor_class.py (TutorClassItem).

CREATE TABLE IF NOT EXISTS tutor_class_item (
    id                  VARCHAR(255) PRIMARY KEY,
    institute_id        VARCHAR(255) NOT NULL,
    kind                VARCHAR(20)  NOT NULL,                   -- topic | quiz
    title               TEXT         NOT NULL DEFAULT '',
    language            VARCHAR(20)  NOT NULL DEFAULT 'en',
    -- What staff wrote: topic {brief, minutes, audience, material}; quiz {questions: [...]}.
    spec_json           JSONB        NOT NULL DEFAULT '{}'::jsonb,
    -- What was prepared from it: {revision, parts: [{n, title, notes}]} in teaching order.
    parts_json          JSONB        NOT NULL DEFAULT '{}'::jsonb,
    -- DRAFT | PREPARING | READY | FAILED | REJECTED
    status              VARCHAR(20)  NOT NULL DEFAULT 'DRAFT',
    error               VARCHAR(400),
    -- Goes up each time the item is prepared again: a class planned from an older one is planned again.
    revision            INTEGER      NOT NULL DEFAULT 0,
    -- Which preparation is under way (a later one makes an earlier one stop writing).
    job_id              VARCHAR(64),
    created_by_user_id  VARCHAR(255),
    created_at          TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at          TIMESTAMP    NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_tutor_class_item_institute ON tutor_class_item (institute_id, created_at);
