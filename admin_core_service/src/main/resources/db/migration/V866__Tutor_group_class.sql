-- Group AI class (ai_service /tutor-class/v1): one AI teacher for a whole batch at
-- a scheduled time. It is scheduled like a live class (live_session.link_type =
-- 'ai_class', no meeting link); these tables hold what it teaches and what happened.
-- Models: ai_service/app/models/tutor_class.py. Nothing reads them until the
-- feature is switched on for an institute (platform setting tutor.class.institutes).

-- What an AI class teaches: one row per live session (the series).
CREATE TABLE IF NOT EXISTS tutor_class_setup (
    live_session_id     VARCHAR(255) PRIMARY KEY,
    institute_id        VARCHAR(255) NOT NULL,
    slide_ids_json      JSONB        NOT NULL DEFAULT '[]'::jsonb,
    package_session_id  VARCHAR(255),
    language            VARCHAR(20),
    options_json        JSONB        NOT NULL DEFAULT '{}'::jsonb,
    created_by_user_id  VARCHAR(255),
    created_at          TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at          TIMESTAMP    NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_tutor_class_setup_institute ON tutor_class_setup (institute_id);

-- One class that is being, or has been, given: one row per scheduled occurrence.
CREATE TABLE IF NOT EXISTS tutor_class (
    id               VARCHAR(255) PRIMARY KEY,
    institute_id     VARCHAR(255) NOT NULL,
    live_session_id  VARCHAR(255) NOT NULL,
    schedule_id      VARCHAR(255) NOT NULL,
    title            TEXT,
    language         VARCHAR(20),
    plan_ids_json    JSONB        NOT NULL DEFAULT '[]'::jsonb,
    config_json      JSONB        NOT NULL DEFAULT '{}'::jsonb,
    room_name        VARCHAR(120) NOT NULL,
    status           VARCHAR(20)  NOT NULL DEFAULT 'WAITING',
    starts_at        TIMESTAMP    NOT NULL,
    claimed_by       VARCHAR(120),
    heartbeat_at     TIMESTAMP,
    checkpoint_json  JSONB,
    summary_json     JSONB,
    started_at       TIMESTAMP,
    ended_at         TIMESTAMP,
    end_reason       VARCHAR(40),
    minutes_charged  INTEGER      NOT NULL DEFAULT 0,
    -- Seconds of teaching counted so far: a server that carries the class on
    -- continues the meter from here instead of guessing.
    taught_seconds   INTEGER      NOT NULL DEFAULT 0,
    created_at       TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at       TIMESTAMP    NOT NULL DEFAULT now(),
    CONSTRAINT uq_tutor_class_schedule UNIQUE (schedule_id)
);
CREATE INDEX IF NOT EXISTS idx_tutor_class_institute ON tutor_class (institute_id, starts_at);
CREATE INDEX IF NOT EXISTS idx_tutor_class_live_session ON tutor_class (live_session_id);
-- The classes a server may have to pick up: only the ones not yet over.
CREATE INDEX IF NOT EXISTS idx_tutor_class_open ON tutor_class (heartbeat_at) WHERE status IN ('WAITING', 'LIVE');

-- Who has a seat in a class. The seat id shown in the room is random; the name stays here.
CREATE TABLE IF NOT EXISTS tutor_class_member (
    id            VARCHAR(255) PRIMARY KEY,
    class_id      VARCHAR(255) NOT NULL REFERENCES tutor_class (id) ON DELETE CASCADE,
    user_id       VARCHAR(255) NOT NULL,
    identity      VARCHAR(64)  NOT NULL,
    name          VARCHAR(255),
    role          VARCHAR(20)  NOT NULL DEFAULT 'LEARNER',
    joined_at     TIMESTAMP    NOT NULL DEFAULT now(),
    last_join_at  TIMESTAMP    NOT NULL DEFAULT now(),
    result_json   JSONB,
    CONSTRAINT uq_tutor_class_member_user UNIQUE (class_id, user_id),
    CONSTRAINT uq_tutor_class_member_identity UNIQUE (class_id, identity)
);
CREATE INDEX IF NOT EXISTS idx_tutor_class_member_user ON tutor_class_member (user_id);

-- Each question asked in a class, with the room's answers.
CREATE TABLE IF NOT EXISTS tutor_class_round (
    id           VARCHAR(255) PRIMARY KEY,
    class_id     VARCHAR(255) NOT NULL REFERENCES tutor_class (id) ON DELETE CASCADE,
    round_id     VARCHAR(255) NOT NULL,
    record_json  JSONB        NOT NULL,
    created_at   TIMESTAMP    NOT NULL DEFAULT now(),
    CONSTRAINT uq_tutor_class_round UNIQUE (class_id, round_id)
);

-- Price: one flat rate per started minute of teaching, charged to the institute
-- whatever the number of learners (600 credits per class hour). The voice, the
-- model and the face inside the class are part of it.
-- Must agree with DEFAULT_TOOL_PRICING in ai_service/app/services/tool_cost_estimator.py.
INSERT INTO ai_tool_pricing (tool_key, request_type, flat_base_credits, per_unit_credits, unit_field, params_json)
VALUES ('tutor_class_minute', 'conversation', 0, 10, 'audio_minutes', '{"min_credits": "0"}'::jsonb)
ON CONFLICT (tool_key) DO NOTHING;

-- Its own line in usage reports. Not part of plan allowances and not under
-- per-person usage limits: a class is one charge for the whole room.
INSERT INTO ai_use_case_catalog
    (use_case, feature_group, label, label_template, count_unit_label, model_use_case,
     legacy_request_types, tool_keys, capability_key, default_surface, actor_kind, unit_kind,
     plan_eligible, limit_eligible, reserve_on_authorize, intentionally_separate, display_order, updated_by)
VALUES
    ('tutor_class', 'tutor', 'AI class (minutes)', '{label} · {minutes} min', 'minutes', NULL,
     '{}', '{tutor_class_minute}', NULL, 'SCHEDULED', 'SYSTEM', 'MINUTES',
     FALSE, FALSE, FALSE, FALSE, 61, 'V866')
ON CONFLICT (use_case) DO NOTHING;
