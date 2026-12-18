-- ================================================================================
-- V850: Blog topic researcher: tables + use-case catalog row
--
-- Contract: BLOG_TOPIC_RESEARCHER_PLAN.md. admin_core only OWNS the schema;
-- ai_service (app/services/blog_topics/) reads and writes these tables with raw SQL.
--
-- One agent per institute researches what the institute's readers search for and
-- keeps a ranked list of blog topics (blog_topic) for the course-catalogue blog
-- (catalogue_blog_post). The blog engine's Create blog form shows them under
-- "Find topics"; picking one fills the form. The researcher never writes a post.
--
-- PROD SAFETY: only CREATE TABLE / CREATE INDEX on NEW tables and one seed row.
-- No ALTER of an existing table, no foreign key to an existing table.
-- Idempotent: IF NOT EXISTS + ON CONFLICT DO NOTHING.
-- ================================================================================

SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '120s';

-- -------------------------------------------------------------------------------
-- 1. blog_topic_agent: one live agent per institute
--    brief_json    niche the agent researches (audience, seeds, competitors, geo,
--                  languages, AI prompts); derived by AI, editable by an admin
--    cursor_json   when each sweep last ran and where the seed rotation stands
-- -------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS blog_topic_agent (
    id               VARCHAR(36)   PRIMARY KEY DEFAULT gen_random_uuid()::text,
    institute_id     VARCHAR(255)  NOT NULL,
    status           VARCHAR(16)   NOT NULL DEFAULT 'ACTIVE',
    brief_json       JSONB         NULL,
    brief_source     VARCHAR(12)   NULL,      -- AUTO (derived) | EDITED (an admin changed it)
    brief_hash       VARCHAR(64)   NULL,      -- hash of what the AUTO brief was derived from
    brief_built_at   TIMESTAMPTZ   NULL,
    settings_json    JSONB         NOT NULL DEFAULT '{"tz":"Asia/Kolkata","sweep_hour":1}'::jsonb,
    cursor_json      JSONB         NOT NULL DEFAULT '{}'::jsonb,
    monthly_usd_cap  NUMERIC(10,2) NOT NULL DEFAULT 30,
    last_tick_at     TIMESTAMPTZ   NULL,
    tick_owner       VARCHAR(64)   NULL,
    tick_until       TIMESTAMPTZ   NULL,
    last_error       TEXT          NULL,
    created_by       VARCHAR(255)  NULL,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT blog_topic_agent_status_valid CHECK (status IN ('ACTIVE','PAUSED','ARCHIVED')),
    CONSTRAINT blog_topic_agent_cap_nonneg   CHECK (monthly_usd_cap >= 0)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_blog_topic_agent_institute_live
    ON blog_topic_agent (institute_id) WHERE status <> 'ARCHIVED';
CREATE INDEX IF NOT EXISTS idx_blog_topic_agent_status ON blog_topic_agent (status);

-- -------------------------------------------------------------------------------
-- 2. blog_topic_signal: one thing a source showed the agent (an autocomplete
--    suggestion, a People-also-ask question, a forum thread, a competitor's new
--    post, a lead's question, a news headline). Deduplicated per agent and source.
--    clustered_at NULL = not yet grouped into a topic.
-- -------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS blog_topic_signal (
    id            BIGSERIAL     PRIMARY KEY,
    agent_id      VARCHAR(36)   NOT NULL REFERENCES blog_topic_agent (id) ON DELETE CASCADE,
    source        VARCHAR(24)   NOT NULL,
    text          VARCHAR(500)  NOT NULL,
    text_hash     VARCHAR(64)   NOT NULL,
    seed          VARCHAR(200)  NULL,
    url           VARCHAR(1000) NULL,
    meta_json     JSONB         NOT NULL DEFAULT '{}'::jsonb,
    hits          INT           NOT NULL DEFAULT 1,
    first_seen_at TIMESTAMPTZ   NOT NULL DEFAULT now(),
    last_seen_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    clustered_at  TIMESTAMPTZ   NULL,
    topic_id      VARCHAR(36)   NULL,
    CONSTRAINT uq_blog_topic_signal UNIQUE (agent_id, source, text_hash)
);
CREATE INDEX IF NOT EXISTS idx_blog_topic_signal_unclustered
    ON blog_topic_signal (agent_id, first_seen_at) WHERE clustered_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_blog_topic_signal_topic ON blog_topic_signal (topic_id);
CREATE INDEX IF NOT EXISTS idx_blog_topic_signal_seen ON blog_topic_signal (last_seen_at);

-- -------------------------------------------------------------------------------
-- 3. blog_topic: a ranked topic suggestion
--    The Create blog form's "Find topics" list reads these; one topic fills the form.
--    kind     NEW (no post covers it) | REFRESH (an existing post should be updated)
--    status   SUGGESTED -> ACCEPTED / REJECTED (an admin) -> IN_DRAFT (Generate was
--             pressed, a draft exists) -> WRITTEN (published); EXPIRED when it went
--             stale without a decision
--    format   the form's blog type: COMPARISON | ALTERNATIVES | BEST_LIST | HOW_TO |
--             TREND | CASE_STUDY
--    plan_json     the rest of the form: audience, competitors to cover, angle
--    post_id       the catalogue_blog_post written from it (target_post_id is the
--                  existing post a REFRESH updates)
--    metrics_json  volume, cpc, competition, difficulty, monthly trend, top results
--    score_json    the score's parts, so the list can say why a topic ranks
-- -------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS blog_topic (
    id                 VARCHAR(36)   PRIMARY KEY DEFAULT gen_random_uuid()::text,
    agent_id           VARCHAR(36)   NOT NULL REFERENCES blog_topic_agent (id) ON DELETE CASCADE,
    institute_id       VARCHAR(255)  NOT NULL,
    kind               VARCHAR(12)   NOT NULL DEFAULT 'NEW',
    status             VARCHAR(16)   NOT NULL DEFAULT 'SUGGESTED',
    title              VARCHAR(300)  NOT NULL,
    primary_keyword    VARCHAR(200)  NOT NULL,
    keyword_norm       VARCHAR(200)  NOT NULL,
    secondary_keywords JSONB         NOT NULL DEFAULT '[]'::jsonb,
    questions_json     JSONB         NOT NULL DEFAULT '[]'::jsonb,
    format             VARCHAR(24)   NOT NULL,
    intent             VARCHAR(16)   NOT NULL,
    buyer_fit          SMALLINT      NOT NULL DEFAULT 0,
    language           VARCHAR(8)    NOT NULL DEFAULT 'en',
    why_now            VARCHAR(600)  NULL,
    target_post_id     VARCHAR(255)  NULL,
    plan_json          JSONB         NOT NULL DEFAULT '{}'::jsonb,
    post_id            VARCHAR(255)  NULL,
    evidence_json      JSONB         NOT NULL DEFAULT '{}'::jsonb,
    metrics_json       JSONB         NOT NULL DEFAULT '{}'::jsonb,
    metrics_at         TIMESTAMPTZ   NULL,
    score              NUMERIC(6,2)  NOT NULL DEFAULT 0,
    score_json         JSONB         NOT NULL DEFAULT '{}'::jsonb,
    expires_at         TIMESTAMPTZ   NULL,
    decided_by         VARCHAR(255)  NULL,
    decided_at         TIMESTAMPTZ   NULL,
    reject_reason      VARCHAR(500)  NULL,
    first_seen_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    last_seen_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT blog_topic_kind_valid   CHECK (kind IN ('NEW','REFRESH')),
    CONSTRAINT blog_topic_status_valid CHECK (status IN ('SUGGESTED','ACCEPTED','REJECTED','IN_DRAFT','WRITTEN','EXPIRED')),
    CONSTRAINT blog_topic_format_valid CHECK (format IN ('COMPARISON','ALTERNATIVES','BEST_LIST','HOW_TO','TREND','CASE_STUDY')),
    CONSTRAINT uq_blog_topic_keyword   UNIQUE (agent_id, keyword_norm)
);
CREATE INDEX IF NOT EXISTS idx_blog_topic_list ON blog_topic (agent_id, status, score DESC);
CREATE INDEX IF NOT EXISTS idx_blog_topic_institute ON blog_topic (institute_id);

-- -------------------------------------------------------------------------------
-- 4. blog_topic_day: per-agent daily counters (day in the agent's time zone)
-- -------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS blog_topic_day (
    agent_id     VARCHAR(36)   NOT NULL REFERENCES blog_topic_agent (id) ON DELETE CASCADE,
    day          DATE          NOT NULL,
    signals      INT           NOT NULL DEFAULT 0,
    topics_new   INT           NOT NULL DEFAULT 0,
    searches     INT           NOT NULL DEFAULT 0,
    paid_calls   INT           NOT NULL DEFAULT 0,
    llm_calls    INT           NOT NULL DEFAULT 0,
    cost_usd     NUMERIC(12,6) NOT NULL DEFAULT 0,
    PRIMARY KEY (agent_id, day)
);

-- -------------------------------------------------------------------------------
-- 5. blog_topic_search_cache: provider replies reused for a few days
--    (key = sha256(provider|kind|query|params); age decided in ai_service)
-- -------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS blog_topic_search_cache (
    key          VARCHAR(64) PRIMARY KEY,
    provider     VARCHAR(16) NOT NULL,
    kind         VARCHAR(24) NOT NULL,
    query        TEXT        NOT NULL,
    results_json JSONB       NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_blog_topic_search_cache_created ON blog_topic_search_cache (created_at);

-- -------------------------------------------------------------------------------
-- 6. blog_topic_competitor_url: every URL seen in a competitor's sitemap or feed,
--    so a new post or page shows up as new the next day
-- -------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS blog_topic_competitor_url (
    agent_id      VARCHAR(36)   NOT NULL REFERENCES blog_topic_agent (id) ON DELETE CASCADE,
    url_hash      VARCHAR(64)   NOT NULL,
    domain        VARCHAR(255)  NOT NULL,
    url           VARCHAR(1000) NOT NULL,
    lastmod       VARCHAR(40)   NULL,
    first_seen_at TIMESTAMPTZ   NOT NULL DEFAULT now(),
    PRIMARY KEY (agent_id, url_hash)
);
CREATE INDEX IF NOT EXISTS idx_blog_topic_competitor_url_domain ON blog_topic_competitor_url (agent_id, domain);

-- -------------------------------------------------------------------------------
-- 7. Metering vocabulary: the researcher's AI calls are system work, written as
--    record-only usage rows (request_type 'agent', already allowed) under this
--    use case. Not charged per call; no tool keys.
-- -------------------------------------------------------------------------------
INSERT INTO ai_use_case_catalog
    (use_case, feature_group, label, label_template, count_unit_label, model_use_case,
     legacy_request_types, tool_keys, capability_key, default_surface, actor_kind, unit_kind,
     plan_eligible, limit_eligible, reserve_on_authorize, intentionally_separate, display_order, updated_by)
VALUES ('blog_topics', 'content', 'Blog topic researcher', NULL, 'topics', NULL,
        '{}', '{}', NULL, 'SCHEDULED', 'SYSTEM', 'TOKENS',
        FALSE, FALSE, FALSE, FALSE, 85, 'V850')
ON CONFLICT (use_case) DO NOTHING;
