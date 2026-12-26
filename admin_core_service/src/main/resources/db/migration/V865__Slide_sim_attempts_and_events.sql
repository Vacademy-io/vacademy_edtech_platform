-- Simulations: what a learner did, step by step.
--
-- A simulation is, for now, an HTML document slide whose page posts
-- `vacademy:sim` messages to the learner app. The app passes them on and they land here:
--   slide_sim_attempt: one row per run of one part (story, case, level) by one learner.
--                      client_key is the attempt key the page made, so a retried request
--                      finds the same row. Limits on attempts count these rows.
--   slide_sim_event:   one row per thing that happened in the attempt, in order (seq).
--     block:  the kind of action: look | say | decide | point | amount | step | control,
--             `system` for what the simulation itself did, `other` for anything else.
--     action / target: short stable names (what was done, to what). Reports group by them.
--     label:  a sentence for the teacher.
--     value_json: the fact itself (the words typed, the depth chosen, the place pointed at).
--     state_json: the situation at that moment (the case clock, the readings on screen).
--     mark:   the simulation's own judgement, when it gives one: good | unsafe | late |
--             missed | info. Kept apart from the facts so marking can change later.
--     at_ms:  milliseconds since the learner could first act, by the page's clock.
-- Everything is reported by the page in the learner's browser, like a game score.
CREATE TABLE IF NOT EXISTS public.slide_sim_attempt (
    id                 varchar(36)   PRIMARY KEY,
    slide_id           varchar(255)  NOT NULL,
    institute_id       varchar(255)  NOT NULL,
    package_session_id varchar(255)  NULL,
    user_id            varchar(255)  NOT NULL,
    client_key         varchar(64)   NOT NULL,
    sim_version        varchar(60)   NULL,
    part               varchar(80)   NULL,
    part_label         varchar(200)  NULL,
    status             varchar(16)   NOT NULL DEFAULT 'IN_PROGRESS',
    outcome            varchar(80)   NULL,
    outcome_label      varchar(300)  NULL,
    event_count        integer       NOT NULL DEFAULT 0,
    step_count         integer       NOT NULL DEFAULT 0,
    flagged_count      integer       NOT NULL DEFAULT 0,
    active_ms          bigint        NULL,
    started_at         timestamp     NOT NULL DEFAULT now(),
    last_event_at      timestamp     NULL,
    finished_at        timestamp     NULL
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_slide_sim_attempt_key
    ON public.slide_sim_attempt (user_id, slide_id, client_key);
CREATE INDEX IF NOT EXISTS idx_slide_sim_attempt_slide
    ON public.slide_sim_attempt (slide_id, institute_id, started_at DESC);
CREATE INDEX IF NOT EXISTS idx_slide_sim_attempt_user_day
    ON public.slide_sim_attempt (user_id, started_at);

CREATE TABLE IF NOT EXISTS public.slide_sim_event (
    attempt_id  varchar(36)   NOT NULL,
    seq         integer       NOT NULL,
    at_ms       bigint        NULL,
    block       varchar(16)   NOT NULL,
    action      varchar(60)   NOT NULL,
    target      varchar(120)  NULL,
    label       varchar(300)  NULL,
    value_json  text          NULL,
    state_json  text          NULL,
    mark        varchar(16)   NULL,
    created_at  timestamp     NOT NULL DEFAULT now(),
    PRIMARY KEY (attempt_id, seq)
);
