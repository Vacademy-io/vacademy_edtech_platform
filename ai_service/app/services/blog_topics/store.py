"""SQL for the blog topic researcher (tables from V851). Every function takes an open session.

Raw SQL through SQLAlchemy text(), like the Lead Agent's store: admin_core owns the schema,
ai_service reads and writes it.
"""
from __future__ import annotations

import hashlib
import json
import re
from datetime import date, datetime
from decimal import Decimal
from typing import Any, Dict, Iterable, List, Optional, Sequence
from urllib.parse import urlparse

from sqlalchemy import text
from sqlalchemy.orm import Session

TICK_LEASE_S = 20 * 60
CACHE_DAYS = {"autocomplete": 7, "serp": 7, "news": 1, "planner": 30, "ideas": 30, "ai_answer": 7, "page": 3,
              "places": 14}
DAY_COUNTERS = ("signals", "topics_new", "searches", "paid_calls", "llm_calls", "cost_usd")
AGENT_COLS = ("id, institute_id, status, brief_json, brief_source, brief_hash, brief_built_at, settings_json, "
              "cursor_json, monthly_usd_cap, last_tick_at, last_error, created_by, created_at, updated_at, "
              "destination_id, name")
TOPIC_COLS = ("id, agent_id, institute_id, kind, status, title, primary_keyword, keyword_norm, secondary_keywords, "
              "questions_json, format, intent, buyer_fit, language, why_now, target_post_id, plan_json, post_id, "
              "evidence_json, "
              "metrics_json, metrics_at, score, score_json, expires_at, decided_by, decided_at, reject_reason, "
              "first_seen_at, last_seen_at, created_at, updated_at")
OPEN_STATUSES = ("SUGGESTED", "ACCEPTED")
DEFAULT_SETTINGS = {"tz": "Asia/Kolkata", "sweep_hour": 1}


def _j(v: Any) -> str:
    return json.dumps(v, default=str, ensure_ascii=False)


def _plain(v: Any) -> Any:
    if isinstance(v, Decimal):
        return float(v)
    if isinstance(v, (datetime, date)):
        return v.isoformat()
    return v


def _row(row) -> Optional[Dict[str, Any]]:
    return None if row is None else {k: _plain(v) for k, v in dict(row).items()}


def _rows(rows) -> List[Dict[str, Any]]:
    return [_row(r) for r in rows]


def norm_keyword(s: str) -> str:
    """Lower case, punctuation to spaces, one space: the identity of a topic per agent."""
    s = re.sub(r"[^\w\s]", " ", str(s or "").lower(), flags=re.UNICODE)
    return " ".join(s.split())[:200]


def text_hash(s: str) -> str:
    return hashlib.sha256(norm_keyword(s).encode("utf-8")).hexdigest()


# ----------------------------------------------------------------------
# agents
# ----------------------------------------------------------------------
def get_agent(db: Session, institute_id: str, agent_id: Optional[str] = None) -> Optional[Dict[str, Any]]:
    """The institute's own engine (no website), or with agent_id one of its engines (a website's)."""
    if agent_id:
        return _row(db.execute(text(f"""
            SELECT {AGENT_COLS} FROM blog_topic_agent
             WHERE id = :a AND institute_id = :i AND status <> 'ARCHIVED'
        """), {"a": agent_id, "i": institute_id}).mappings().first())
    return _row(db.execute(text(f"""
        SELECT {AGENT_COLS} FROM blog_topic_agent
         WHERE institute_id = :i AND status <> 'ARCHIVED' AND destination_id IS NULL
         ORDER BY created_at DESC LIMIT 1
    """), {"i": institute_id}).mappings().first())


def list_agents(db: Session, institute_id: str) -> List[Dict[str, Any]]:
    """Every live engine of the institute: its own first, then one per website (oldest first)."""
    return _rows(db.execute(text(f"""
        SELECT {AGENT_COLS} FROM blog_topic_agent
         WHERE institute_id = :i AND status <> 'ARCHIVED'
         ORDER BY (destination_id IS NOT NULL), created_at
    """), {"i": institute_id}).mappings())


def create_site_agent(db: Session, institute_id: str, destination_id: str, name: str,
                      created_by: Optional[str]) -> Dict[str, Any]:
    """The engine of one website; creates it when the website has none (one per website)."""
    db.execute(text("""
        INSERT INTO blog_topic_agent (institute_id, destination_id, name, created_by, settings_json, monthly_usd_cap)
        VALUES (:i, :d, :n, :u, CAST(:s AS jsonb), 30)
        ON CONFLICT (destination_id) WHERE status <> 'ARCHIVED' AND destination_id IS NOT NULL DO NOTHING
    """), {"i": institute_id, "d": destination_id, "n": name[:120], "u": created_by, "s": _j(DEFAULT_SETTINGS)})
    return _row(db.execute(text(f"""
        SELECT {AGENT_COLS} FROM blog_topic_agent
         WHERE destination_id = :d AND institute_id = :i AND status <> 'ARCHIVED'
    """), {"d": destination_id, "i": institute_id}).mappings().first())  # type: ignore[return-value]


def archive_site_agent(db: Session, agent_id: str, institute_id: str) -> bool:
    """Removes a website's engine (the institute's own engine cannot be removed). Its topics stay."""
    return db.execute(text("""
        UPDATE blog_topic_agent SET status = 'ARCHIVED', updated_at = now()
         WHERE id = :a AND institute_id = :i AND destination_id IS NOT NULL AND status <> 'ARCHIVED'
         RETURNING id
    """), {"a": agent_id, "i": institute_id}).first() is not None


def get_agent_by_id(db: Session, agent_id: str) -> Optional[Dict[str, Any]]:
    return _row(db.execute(text(f"SELECT {AGENT_COLS} FROM blog_topic_agent WHERE id = :a"),
                           {"a": agent_id}).mappings().first())


def create_agent(db: Session, institute_id: str, created_by: Optional[str],
                 settings: Optional[dict] = None, monthly_usd_cap: Optional[float] = None) -> Dict[str, Any]:
    """The institute's live agent; creates it when there is none (the partial unique index keeps one)."""
    # the defaults go in as a parameter: a JSON literal here would hold ":1", which text() reads as a bind
    db.execute(text("""
        INSERT INTO blog_topic_agent (institute_id, created_by, settings_json, monthly_usd_cap)
        VALUES (:i, :u, CAST(:s AS jsonb), COALESCE(CAST(:c AS numeric), 30))
        ON CONFLICT (institute_id) WHERE status <> 'ARCHIVED' AND destination_id IS NULL DO NOTHING
    """), {"i": institute_id, "u": created_by, "s": _j({**DEFAULT_SETTINGS, **(settings or {})}),
           "c": monthly_usd_cap})
    return get_agent(db, institute_id)  # type: ignore[return-value]


def update_agent(db: Session, agent_id: str, *, status: Optional[str] = None, settings: Optional[dict] = None,
                 monthly_usd_cap: Optional[float] = None) -> None:
    sets, params = ["updated_at = now()"], {"a": agent_id}
    if status:
        sets.append("status = :st")
        params["st"] = status
    if settings is not None:
        sets.append("settings_json = settings_json || CAST(:s AS jsonb)")
        params["s"] = _j(settings)
    if monthly_usd_cap is not None:
        sets.append("monthly_usd_cap = :c")
        params["c"] = monthly_usd_cap
    db.execute(text(f"UPDATE blog_topic_agent SET {', '.join(sets)} WHERE id = :a"), params)


def set_brief(db: Session, agent_id: str, brief: dict, source: str, brief_hash: Optional[str]) -> None:
    db.execute(text("""
        UPDATE blog_topic_agent SET brief_json = CAST(:b AS jsonb), brief_source = :src, brief_hash = :h,
               brief_built_at = now(), updated_at = now() WHERE id = :a
    """), {"b": _j(brief), "src": source, "h": brief_hash, "a": agent_id})


JOB_KEYS = ("find", "write", "engine_run", "context")  # one running job of each kind per institute
KEPT_KEYS = JOB_KEYS + ("engine", "contexts", "site", "gsc", "competition")              # cursor keys set_cursor never overwrites


def set_cursor(db: Session, agent_id: str, cursor: dict) -> None:
    """Rotation and sweep state. The running jobs and the blog engine's state are kept as they are."""
    c = {k: v for k, v in (cursor or {}).items() if k not in KEPT_KEYS}
    db.execute(text("""
        UPDATE blog_topic_agent
           SET cursor_json = CAST(:c AS jsonb) || (
                   SELECT COALESCE(jsonb_object_agg(e.key, e.value), '{}'::jsonb)
                     FROM jsonb_each(cursor_json) e WHERE e.key = ANY(CAST(:kept AS text[])))
         WHERE id = :a
    """), {"c": _j(c), "kept": list(KEPT_KEYS), "a": agent_id})


# ----------------------------------------------------------------------
# jobs (Find topics, Write a post, an engine run): one at a time of each kind per institute, state in
# cursor_json.<kind> so any replica can answer the poll
# ----------------------------------------------------------------------
FIND_STALE_S = 5 * 60
JOB_STALE_S = {"find": FIND_STALE_S, "write": 6 * 60, "engine_run": 20 * 60, "context": 20 * 60}


def _key(kind: str) -> str:
    if kind not in JOB_KEYS:
        raise ValueError(f"unknown job kind {kind!r}")
    return kind


def claim_job(db: Session, agent_id: str, kind: str, job: dict) -> Optional[dict]:
    """Start `job` unless one of this kind is running (and not stale). None when claimed, else the running job."""
    k = _key(kind)
    row = db.execute(text("""
        UPDATE blog_topic_agent SET cursor_json = jsonb_set(cursor_json, CAST(:path AS text[]), CAST(:j AS jsonb)),
                                    updated_at = now()
         WHERE id = :a
           AND (COALESCE(cursor_json->CAST(:k AS text)->>'status', '') <> 'running'
                OR CAST(cursor_json->CAST(:k AS text)->>'started_at' AS timestamptz)
                   < now() - (CAST(:s AS integer) * interval '1 second'))
        RETURNING id
    """), {"path": [k], "j": _j(job), "a": agent_id, "k": k, "s": JOB_STALE_S[k]}).first()
    if row:
        return None
    return get_job(db, agent_id, k) or {}


def set_job(db: Session, agent_id: str, kind: str, job_id: str, patch: dict) -> None:
    """Merge `patch` into the job, only while it is still this job."""
    k = _key(kind)
    db.execute(text("""
        UPDATE blog_topic_agent
           SET cursor_json = jsonb_set(cursor_json, CAST(:path AS text[]),
                                       (cursor_json->CAST(:k AS text)) || CAST(:p AS jsonb))
         WHERE id = :a AND cursor_json->CAST(:k AS text)->>'id' = :j
    """), {"path": [k], "k": k, "p": _j(patch), "a": agent_id, "j": job_id})


def get_job(db: Session, agent_id: str, kind: str) -> Optional[dict]:
    v = db.execute(text("SELECT cursor_json->CAST(:k AS text) FROM blog_topic_agent WHERE id = :a"),
                   {"k": _key(kind), "a": agent_id}).scalar()
    return _plain(v)


def claim_find(db: Session, agent_id: str, job: dict) -> Optional[dict]:
    return claim_job(db, agent_id, "find", job)


def set_find(db: Session, agent_id: str, job_id: str, patch: dict) -> None:
    set_job(db, agent_id, "find", job_id, patch)


def get_find(db: Session, agent_id: str) -> Optional[dict]:
    return get_job(db, agent_id, "find")


def keep_context(db: Session, agent_id: str, kept: dict, keep: int = 10) -> None:
    """Prepend a read context to cursor_json.contexts (the newest `keep`), for Find and the writer to name."""
    db.execute(text("""
        UPDATE blog_topic_agent
           SET cursor_json = jsonb_set(cursor_json, '{contexts}', (
                   SELECT COALESCE(jsonb_agg(c ORDER BY n), '[]'::jsonb) FROM (
                       SELECT c, n FROM jsonb_array_elements(
                           CAST(:c AS jsonb) || COALESCE(cursor_json->'contexts', '[]'::jsonb))
                           WITH ORDINALITY AS t(c, n)
                       ORDER BY n LIMIT :keep) x))
         WHERE id = :a
    """), {"c": _j([kept]), "keep": int(keep), "a": agent_id})


# ----------------------------------------------------------------------
# blog engine: settings in settings_json.engine, state (runs, last run) in cursor_json.engine
# ----------------------------------------------------------------------
def engine_agents(db: Session) -> List[Dict[str, Any]]:
    """Agents whose blog engine is switched on."""
    return _rows(db.execute(text(f"""
        SELECT {AGENT_COLS} FROM blog_topic_agent
         WHERE status = 'ACTIVE' AND settings_json->'engine'->>'enabled' = 'true'
    """)).mappings())


def set_cursor_key(db: Session, agent_id: str, key: str, value: Any) -> None:
    """Replace one top-level key of cursor_json (e.g. site: what the engine learned from its website)."""
    db.execute(text("""
        UPDATE blog_topic_agent SET cursor_json = jsonb_set(cursor_json, CAST(:path AS text[]), CAST(:v AS jsonb))
         WHERE id = :a
    """), {"path": [key], "v": _j(value), "a": agent_id})


def set_engine_state(db: Session, agent_id: str, patch: dict) -> None:
    """Merge `patch` into cursor_json.engine (e.g. which context the engine read, and when)."""
    db.execute(text("""
        UPDATE blog_topic_agent
           SET cursor_json = jsonb_set(cursor_json, '{engine}', COALESCE(cursor_json->'engine', '{}'::jsonb)
                                                               || CAST(:p AS jsonb))
         WHERE id = :a
    """), {"p": _j(patch), "a": agent_id})


def add_engine_run(db: Session, agent_id: str, run: dict, keep: int = 60) -> None:
    """Prepend a run to cursor_json.engine.runs (the newest `keep`) and note its day."""
    db.execute(text("""
        UPDATE blog_topic_agent
           SET cursor_json = jsonb_set(cursor_json, '{engine}',
                   COALESCE(cursor_json->'engine', '{}'::jsonb) || jsonb_build_object(
                       'last_run_day', CAST(:day AS text),
                       'runs', (SELECT COALESCE(jsonb_agg(r ORDER BY n), '[]'::jsonb) FROM (
                                   SELECT r, n FROM jsonb_array_elements(
                                       CAST(:run AS jsonb) || COALESCE(cursor_json->'engine'->'runs', '[]'::jsonb))
                                       WITH ORDINALITY AS t(r, n)
                                   ORDER BY n LIMIT :keep) x)))
         WHERE id = :a
    """), {"day": run.get("day"), "run": _j([run]), "keep": int(keep), "a": agent_id})


def update_engine_run(db: Session, agent_id: str, run_id: str, patch: dict) -> None:
    """Merge `patch` into the engine run with this id (e.g. a draft that was later published)."""
    db.execute(text("""
        UPDATE blog_topic_agent
           SET cursor_json = jsonb_set(cursor_json, '{engine,runs}', (
                   SELECT COALESCE(jsonb_agg(CASE WHEN r->>'id' = :rid THEN r || CAST(:p AS jsonb) ELSE r END
                                             ORDER BY n), '[]'::jsonb)
                     FROM jsonb_array_elements(cursor_json->'engine'->'runs') WITH ORDINALITY AS t(r, n)))
         WHERE id = :a AND cursor_json->'engine'->'runs' IS NOT NULL
    """), {"rid": run_id, "p": _j(patch), "a": agent_id})


def set_error(db: Session, agent_id: str, error: Optional[str]) -> None:
    db.execute(text("UPDATE blog_topic_agent SET last_error = :e WHERE id = :a"),
               {"e": (error or None) and str(error)[:2000], "a": agent_id})


def claim_next_agent(db: Session, *, institutes: Optional[Sequence[str]], owner: str, min_interval_s: int,
                     lease_s: int = TICK_LEASE_S, only_agent: Optional[str] = None) -> Optional[Dict[str, Any]]:
    """Lease ONE due ACTIVE agent (tick_owner / tick_until, SKIP LOCKED). institutes None = all."""
    params: Dict[str, Any] = {"gap": int(min_interval_s), "owner": owner[:64], "lease": int(lease_s)}
    where = ["status = 'ACTIVE'", "(tick_until IS NULL OR tick_until < now())",
             "(last_tick_at IS NULL OR last_tick_at < now() - (CAST(:gap AS integer) * interval '1 second'))"]
    if institutes is not None:
        where.append("institute_id = ANY(CAST(:ids AS VARCHAR[]))")
        params["ids"] = list(institutes)
    if only_agent:
        where.append("id = :only")
        params["only"] = only_agent
    cols = ", ".join("a." + c.strip() for c in AGENT_COLS.split(","))
    return _row(db.execute(text(f"""
        WITH due AS (
            SELECT id FROM blog_topic_agent WHERE {' AND '.join(where)}
             ORDER BY last_tick_at NULLS FIRST LIMIT 1 FOR UPDATE SKIP LOCKED
        )
        UPDATE blog_topic_agent a SET last_tick_at = now(), tick_owner = CAST(:owner AS VARCHAR),
               tick_until = now() + (CAST(:lease AS integer) * interval '1 second')
          FROM due WHERE a.id = due.id
        RETURNING {cols}
    """), params).mappings().first())


def renew_tick(db: Session, agent_id: str, owner: str, lease_s: int = TICK_LEASE_S) -> bool:
    return db.execute(text("""
        UPDATE blog_topic_agent SET tick_until = now() + (CAST(:lease AS integer) * interval '1 second')
         WHERE id = :a AND tick_owner = :o AND tick_until > now() RETURNING id
    """), {"a": agent_id, "o": owner[:64], "lease": int(lease_s)}).first() is not None


def release_tick(db: Session, agent_id: str, owner: str) -> None:
    db.execute(text("""
        UPDATE blog_topic_agent SET tick_owner = NULL, tick_until = NULL, last_tick_at = now()
         WHERE id = :a AND tick_owner = :o
    """), {"a": agent_id, "o": owner[:64]})


def force_tick(db: Session, agent_id: str, force: Iterable[str] = ()) -> None:
    """Run now: the next tick picks the agent up; `force` names sweeps to run even if not due."""
    db.execute(text("""
        UPDATE blog_topic_agent SET last_tick_at = NULL,
               cursor_json = cursor_json || jsonb_build_object('force', CAST(:f AS jsonb))
         WHERE id = :a
    """), {"a": agent_id, "f": _j(sorted(set(force)))})


# ----------------------------------------------------------------------
# day counters and money
# ----------------------------------------------------------------------
def bump_day(db: Session, agent_id: str, day: date, **deltas: Any) -> None:
    cols = [c for c in DAY_COUNTERS if deltas.get(c)]
    if not cols:
        return
    params: Dict[str, Any] = {"a": agent_id, "d": day, **{c: deltas[c] for c in cols}}
    db.execute(text(f"""
        INSERT INTO blog_topic_day (agent_id, day, {', '.join(cols)})
        VALUES (:a, :d, {', '.join(':' + c for c in cols)})
        ON CONFLICT (agent_id, day) DO UPDATE SET
            {', '.join(f'{c} = blog_topic_day.{c} + EXCLUDED.{c}' for c in cols)}
    """), params)


def month_cost(db: Session, agent_id: str, since: date) -> float:
    row = db.execute(text("SELECT COALESCE(SUM(cost_usd), 0) FROM blog_topic_day WHERE agent_id = :a AND day >= :d"),
                     {"a": agent_id, "d": since}).first()
    return float(row[0] or 0)


def day_stats(db: Session, agent_id: str, since: date) -> List[Dict[str, Any]]:
    return _rows(db.execute(text(f"""
        SELECT day, {', '.join(DAY_COUNTERS)} FROM blog_topic_day WHERE agent_id = :a AND day >= :d ORDER BY day
    """), {"a": agent_id, "d": since}).mappings())


# ----------------------------------------------------------------------
# provider cache
# ----------------------------------------------------------------------
def cached(db: Session, key: str, kind: str) -> Optional[Any]:
    row = db.execute(text("""
        SELECT results_json FROM blog_topic_search_cache
         WHERE key = :k AND created_at > now() - (CAST(:d AS integer) * interval '1 day')
    """), {"k": key, "d": CACHE_DAYS.get(kind, 7)}).first()
    return row[0] if row else None


def put_cache(db: Session, *, key: str, provider: str, kind: str, query: str, results: Any) -> None:
    db.execute(text("""
        INSERT INTO blog_topic_search_cache (key, provider, kind, query, results_json, created_at)
        VALUES (:k, :p, :kind, :q, CAST(:r AS jsonb), now())
        ON CONFLICT (key) DO UPDATE SET results_json = EXCLUDED.results_json, created_at = now()
    """), {"k": key, "p": provider[:16], "kind": kind[:24], "q": query[:2000], "r": _j(results)})


def delete_old_cache(db: Session, max_age_days: int = 31) -> int:
    return len(db.execute(text(
        "DELETE FROM blog_topic_search_cache WHERE created_at < now() - (CAST(:d AS integer) * interval '1 day') "
        "RETURNING key"), {"d": int(max_age_days)}).fetchall())


# ----------------------------------------------------------------------
# signals
# ----------------------------------------------------------------------
def add_signals(db: Session, agent_id: str, signals: Sequence[Dict[str, Any]]) -> int:
    """Upsert signals; a repeat bumps hits and last_seen_at (and re-opens it for clustering when it was
    clustered more than 7 days ago, so a question that keeps coming back keeps its topic fresh).
    Returns how many were new."""
    new = 0
    for s in signals:
        txt = " ".join(str(s.get("text") or "").split())[:500]
        if len(txt) < 3:
            continue
        row = db.execute(text("""
            INSERT INTO blog_topic_signal (agent_id, source, text, text_hash, seed, url, meta_json)
            VALUES (:a, :src, :t, :h, :seed, :url, CAST(:m AS jsonb))
            ON CONFLICT (agent_id, source, text_hash) DO UPDATE SET
                hits = blog_topic_signal.hits + 1, last_seen_at = now(),
                meta_json = blog_topic_signal.meta_json || EXCLUDED.meta_json,
                clustered_at = CASE WHEN blog_topic_signal.clustered_at < now() - interval '7 days'
                                    THEN NULL ELSE blog_topic_signal.clustered_at END
            RETURNING (xmax = 0) AS inserted
        """), {"a": agent_id, "src": str(s.get("source") or "other")[:24], "t": txt, "h": text_hash(txt),
               "seed": (str(s["seed"])[:200] if s.get("seed") else None),
               "url": (str(s["url"])[:1000] if s.get("url") else None), "m": _j(s.get("meta") or {})}).first()
        if row and row[0]:
            new += 1
    return new


def unclustered(db: Session, agent_id: str, limit: int) -> List[Dict[str, Any]]:
    return _rows(db.execute(text("""
        SELECT id, source, text, seed, url, meta_json, hits FROM blog_topic_signal
         WHERE agent_id = :a AND clustered_at IS NULL
         ORDER BY hits DESC, first_seen_at LIMIT :n
    """), {"a": agent_id, "n": int(limit)}).mappings())


def mark_clustered(db: Session, signal_ids: Sequence[int], topic_id: Optional[str]) -> None:
    if not signal_ids:
        return
    db.execute(text("""
        UPDATE blog_topic_signal SET clustered_at = now(), topic_id = COALESCE(:t, topic_id)
         WHERE id = ANY(CAST(:ids AS BIGINT[]))
    """), {"t": topic_id, "ids": [int(i) for i in signal_ids]})


def delete_old_signals(db: Session, days: int = 120) -> int:
    return len(db.execute(text(
        "DELETE FROM blog_topic_signal WHERE last_seen_at < now() - (CAST(:d AS integer) * interval '1 day') "
        "RETURNING id"), {"d": int(days)}).fetchall())


# ----------------------------------------------------------------------
# competitor URLs
# ----------------------------------------------------------------------
def new_competitor_urls(db: Session, agent_id: str, domain: str, urls: Sequence[Dict[str, Any]]) -> List[str]:
    """Remembers the URLs; returns the ones never seen before. The first crawl of a domain returns []
    (everything is old news then), so only later additions become signals."""
    seen_before = db.execute(text("SELECT 1 FROM blog_topic_competitor_url WHERE agent_id = :a AND domain = :d LIMIT 1"),
                             {"a": agent_id, "d": domain}).first() is not None
    fresh: List[str] = []
    for u in urls:
        url = str(u.get("url") or "")[:1000]
        if not url:
            continue
        row = db.execute(text("""
            INSERT INTO blog_topic_competitor_url (agent_id, url_hash, domain, url, lastmod)
            VALUES (:a, :h, :d, :u, :lm) ON CONFLICT DO NOTHING RETURNING url
        """), {"a": agent_id, "h": hashlib.sha256(url.encode()).hexdigest(), "d": domain[:255], "u": url,
               "lm": (str(u.get("lastmod"))[:40] if u.get("lastmod") else None)}).first()
        if row and seen_before:
            fresh.append(url)
    return fresh


# ----------------------------------------------------------------------
# topics
# ----------------------------------------------------------------------
def topics_for_prompt(db: Session, agent_id: str, limit: int = 150) -> List[Dict[str, Any]]:
    """Open and rejected topics, so the AI merges into them and learns from rejections."""
    return _rows(db.execute(text("""
        SELECT id, status, title, primary_keyword, keyword_norm, reject_reason FROM blog_topic
         WHERE agent_id = :a AND status IN ('SUGGESTED','ACCEPTED','REJECTED','IN_DRAFT','WRITTEN')
         ORDER BY (status = 'REJECTED'), last_seen_at DESC LIMIT :n
    """), {"a": agent_id, "n": int(limit)}).mappings())


def upsert_topic(db: Session, agent: Dict[str, Any], t: Dict[str, Any]) -> tuple[str, bool]:
    """Insert or refresh a topic by (agent, keyword_norm). A REJECTED / IN_DRAFT / WRITTEN topic keeps its status;
    an EXPIRED one comes back as SUGGESTED. Evidence is merged. Returns (id, created)."""
    row = db.execute(text("""
        INSERT INTO blog_topic (agent_id, institute_id, kind, title, primary_keyword, keyword_norm,
                                secondary_keywords, questions_json, format, intent, buyer_fit, language, why_now,
                                target_post_id, plan_json, evidence_json, expires_at)
        VALUES (:a, :i, :kind, :title, :kw, :norm, CAST(:sec AS jsonb), CAST(:q AS jsonb), :fmt, :intent, :fit,
                :lang, :why, :target, CAST(:plan AS jsonb), CAST(:ev AS jsonb), :exp)
        ON CONFLICT (agent_id, keyword_norm) DO UPDATE SET
            title = CASE WHEN blog_topic.status IN ('SUGGESTED','EXPIRED') THEN EXCLUDED.title ELSE blog_topic.title END,
            kind = EXCLUDED.kind, target_post_id = EXCLUDED.target_post_id,
            secondary_keywords = EXCLUDED.secondary_keywords, questions_json = EXCLUDED.questions_json,
            why_now = EXCLUDED.why_now, buyer_fit = EXCLUDED.buyer_fit, format = EXCLUDED.format,
            intent = EXCLUDED.intent, plan_json = EXCLUDED.plan_json,
            evidence_json = jsonb_build_object(
                'signals', COALESCE(EXCLUDED.evidence_json->'signals', '[]'::jsonb)
                           || COALESCE(blog_topic.evidence_json->'signals', '[]'::jsonb),
                'sources', COALESCE(EXCLUDED.evidence_json->'sources', '{}'::jsonb)),
            status = CASE WHEN blog_topic.status = 'EXPIRED' THEN 'SUGGESTED' ELSE blog_topic.status END,
            expires_at = EXCLUDED.expires_at, last_seen_at = now(), updated_at = now()
        RETURNING id, (xmax = 0) AS inserted
    """), {"a": agent["id"], "i": agent["institute_id"], "kind": t.get("kind") or "NEW",
           "title": str(t["title"])[:300], "kw": str(t["primary_keyword"])[:200],
           "norm": norm_keyword(t["primary_keyword"]), "sec": _j(t.get("secondary_keywords") or []),
           "q": _j(t.get("questions") or []), "fmt": str(t.get("format") or "HOW_TO")[:24],
           "intent": str(t.get("intent") or "INFORMATIONAL")[:16], "fit": int(t.get("buyer_fit") or 0),
           "lang": str(t.get("language") or "en")[:8], "why": (str(t.get("why_now") or "")[:600] or None),
           "target": t.get("target_post_id"), "plan": _j(t.get("plan") or {}), "ev": _j(t.get("evidence") or {}),
           "exp": t.get("expires_at")}).first()
    # keep the evidence list short: the newest 30 (new evidence is put first)
    db.execute(text("""
        UPDATE blog_topic SET evidence_json = jsonb_set(evidence_json, '{signals}',
               COALESCE((SELECT jsonb_agg(e) FROM (SELECT e FROM jsonb_array_elements(evidence_json->'signals') e
                                                   LIMIT 30) x), '[]'::jsonb))
         WHERE id = :id AND jsonb_array_length(COALESCE(evidence_json->'signals','[]'::jsonb)) > 30
    """), {"id": row[0]})
    return row[0], bool(row[1])


def topics_to_enrich(db: Session, agent_id: str, limit: int, max_age_days: int = 14) -> List[Dict[str, Any]]:
    return _rows(db.execute(text(f"""
        SELECT {TOPIC_COLS} FROM blog_topic
         WHERE agent_id = :a AND status IN ('SUGGESTED','ACCEPTED')
           AND (metrics_at IS NULL OR metrics_at < now() - (CAST(:d AS integer) * interval '1 day'))
         ORDER BY metrics_at NULLS FIRST, buyer_fit DESC, last_seen_at DESC LIMIT :n
    """), {"a": agent_id, "d": int(max_age_days), "n": int(limit)}).mappings())


def open_topics(db: Session, agent_id: str) -> List[Dict[str, Any]]:
    return _rows(db.execute(text(f"SELECT {TOPIC_COLS} FROM blog_topic WHERE agent_id = :a AND status IN "
                                 "('SUGGESTED','ACCEPTED')"), {"a": agent_id}).mappings())


def set_metrics(db: Session, topic_id: str, metrics: dict) -> None:
    db.execute(text("""
        UPDATE blog_topic SET metrics_json = metrics_json || CAST(:m AS jsonb), metrics_at = now(), updated_at = now()
         WHERE id = :id
    """), {"m": _j(metrics), "id": topic_id})


def set_score(db: Session, topic_id: str, score: float, parts: dict) -> None:
    db.execute(text("UPDATE blog_topic SET score = :s, score_json = CAST(:p AS jsonb) WHERE id = :id"),
               {"s": round(float(score), 2), "p": _j(parts), "id": topic_id})


def expire_topics(db: Session, agent_id: str, unseen_days: int = 60) -> int:
    """SUGGESTED topics past expires_at (trend topics) or unseen for `unseen_days` become EXPIRED."""
    return len(db.execute(text("""
        UPDATE blog_topic SET status = 'EXPIRED', updated_at = now()
         WHERE agent_id = :a AND status = 'SUGGESTED'
           AND ((expires_at IS NOT NULL AND expires_at < now())
                OR last_seen_at < now() - (CAST(:d AS integer) * interval '1 day'))
        RETURNING id
    """), {"a": agent_id, "d": int(unseen_days)}).fetchall())


def list_topics(db: Session, agent_id: str, *, statuses: Sequence[str], kind: Optional[str], limit: int,
                offset: int) -> List[Dict[str, Any]]:
    params: Dict[str, Any] = {"a": agent_id, "st": list(statuses), "n": int(limit), "o": int(offset)}
    where = "agent_id = :a AND status = ANY(CAST(:st AS VARCHAR[]))"
    if kind:
        where += " AND kind = :k"
        params["k"] = kind
    return _rows(db.execute(text(f"""
        SELECT {TOPIC_COLS} FROM blog_topic WHERE {where} ORDER BY score DESC, last_seen_at DESC LIMIT :n OFFSET :o
    """), params).mappings())


def count_topics(db: Session, agent_id: str) -> Dict[str, int]:
    return {r[0]: int(r[1]) for r in db.execute(text(
        "SELECT status, count(*) FROM blog_topic WHERE agent_id = :a GROUP BY status"), {"a": agent_id})}


def get_topic(db: Session, topic_id: str, institute_id: str) -> Optional[Dict[str, Any]]:
    return _row(db.execute(text(f"SELECT {TOPIC_COLS} FROM blog_topic WHERE id = :id AND institute_id = :i"),
                           {"id": topic_id, "i": institute_id}).mappings().first())


def decide_topic(db: Session, topic_id: str, institute_id: str, *, status: str, user_id: Optional[str],
                 reason: Optional[str] = None, post_id: Optional[str] = None) -> Optional[Dict[str, Any]]:
    row = db.execute(text("""
        UPDATE blog_topic SET status = :st, decided_by = :u, decided_at = now(), reject_reason = :r,
               post_id = CASE WHEN :st = 'SUGGESTED' THEN NULL ELSE COALESCE(:p, post_id) END, updated_at = now()
         WHERE id = :id AND institute_id = :i RETURNING id
    """), {"st": status, "u": user_id, "r": (reason or None) and reason[:500], "p": post_id, "id": topic_id,
           "i": institute_id}).first()
    return get_topic(db, topic_id, institute_id) if row else None


def use_topic(db: Session, topic_id: str, institute_id: str, *, user_id: Optional[str],
              post_id: Optional[str]) -> tuple[Optional[Dict[str, Any]], bool]:
    """Generate was pressed on a suggestion: SUGGESTED / ACCEPTED -> IN_DRAFT, once. Returns (topic, moved);
    moved is False when the topic was already taken (a second click, another admin, the scheduler)."""
    row = db.execute(text("""
        UPDATE blog_topic SET status = 'IN_DRAFT', decided_by = :u, decided_at = now(),
               post_id = COALESCE(:p, post_id), updated_at = now()
         WHERE id = :id AND institute_id = :i AND status IN ('SUGGESTED','ACCEPTED') RETURNING id
    """), {"u": user_id, "p": post_id, "id": topic_id, "i": institute_id}).first()
    return get_topic(db, topic_id, institute_id), row is not None


def topic_signals(db: Session, topic_id: str, limit: int = 50) -> List[Dict[str, Any]]:
    return _rows(db.execute(text("""
        SELECT source, text, url, hits, first_seen_at, last_seen_at FROM blog_topic_signal
         WHERE topic_id = :t ORDER BY hits DESC, last_seen_at DESC LIMIT :n
    """), {"t": topic_id, "n": int(limit)}).mappings())


# ----------------------------------------------------------------------
# what the institute is and already wrote (read-only)
# ----------------------------------------------------------------------
def institute_profile(db: Session, institute_id: str) -> Dict[str, Any]:
    """Who the institute is: name, kind, where, what it says about itself (long text is cut)."""
    row = db.execute(text("""
        SELECT name, type, country, state, city, website_url, address_line, pin_code, board, affiliation_number,
               staff_strength, school_strength, founded_date,
               LEFT(regexp_replace(COALESCE(description, ''), '<[^>]+>', ' ', 'g'), 1200) AS description,
               LEFT(COALESCE(cover_text_json, ''), 1500) AS cover_text
          FROM institutes WHERE id = :i
    """), {"i": institute_id}).mappings().first()
    return _row(row) or {}


def admin_portal_url(db: Session, institute_id: str) -> Optional[str]:
    """The institute's admin dashboard base URL, for links in staff alerts."""
    v = db.execute(text("SELECT admin_portal_base_url FROM institutes WHERE id = :i"), {"i": institute_id}).scalar()
    if not v:
        return None
    v = str(v).strip()
    return v if v.startswith("http") else f"https://{v}"


def website_json(db: Session, institute_id: str, limit: int = 3) -> List[str]:
    """The institute's live Manage Pages sites (catalogue JSON, default site first), cut for size: the
    text on them (about, results, testimonials) is what the institute already says about itself."""
    rows = db.execute(text("""
        SELECT LEFT(c.catalogue_json, 400000)
          FROM course_catalogue c JOIN catalogue_institute_mapping m ON m.course_catalogue = c.id
         WHERE m.institute_id = :i AND c.catalogue_json IS NOT NULL
           AND COALESCE(c.status, '') <> 'DELETED' AND COALESCE(m.status, '') <> 'DELETED'
         ORDER BY COALESCE(m.is_default, FALSE) DESC, c.updated_at DESC NULLS LAST
         LIMIT :n
    """), {"i": institute_id, "n": int(limit)}).fetchall()
    return [r[0] for r in rows if r[0]]


def lead_campaigns(db: Session, institute_id: str, since_days: int = 180, limit: int = 12) -> List[Dict[str, Any]]:
    """Which lead campaigns (forms) got enquiries lately, most first: what people actually ask about."""
    return _rows(db.execute(text("""
        SELECT a.campaign_name AS name, count(ar.id) AS leads
          FROM audience a JOIN audience_response ar ON ar.audience_id = a.id
         WHERE a.institute_id = :i
           AND ar.submitted_at > now() - (CAST(:d AS integer) * interval '1 day')
         GROUP BY a.campaign_name ORDER BY count(ar.id) DESC LIMIT :n
    """), {"i": institute_id, "d": int(since_days), "n": int(limit)}).mappings())


CITY_FIELD_KEYS = ("city", "current_city", "town", "district", "location", "your_city")


def lead_cities(db: Session, institute_id: str, since_days: int = 180, limit: int = 10) -> List[Dict[str, Any]]:
    """Where the enquiries come from: the lead forms' city answers, counted (no person is read)."""
    return _rows(db.execute(text("""
        SELECT initcap(lower(trim(v.value))) AS city, count(*) AS leads
          FROM audience a
          JOIN audience_response ar ON ar.audience_id = a.id
          JOIN custom_field_values v ON v.source_type = 'AUDIENCE_RESPONSE' AND v.source_id = ar.id
          JOIN custom_fields f ON f.id = v.custom_field_id
         WHERE a.institute_id = :i
           AND ar.submitted_at > now() - (CAST(:d AS integer) * interval '1 day')
           AND (lower(f.field_key) = ANY(CAST(:keys AS VARCHAR[]))
                OR lower(replace(f.field_name, ' ', '_')) = ANY(CAST(:keys AS VARCHAR[])))
           AND length(trim(v.value)) BETWEEN 2 AND 40 AND v.value !~ '[0-9@]'
         GROUP BY initcap(lower(trim(v.value))) ORDER BY count(*) DESC LIMIT :n
    """), {"i": institute_id, "d": int(since_days), "keys": list(CITY_FIELD_KEYS), "n": int(limit)}).mappings())


# ----------------------------------------------------------------------
# the business: what each course earns and converts (aggregates only, no person is read)
# ----------------------------------------------------------------------
def course_economics(db: Session, institute_id: str, since_days: int = 365, limit: int = 40) -> List[Dict[str, Any]]:
    """Per active course, over `since_days`: list price (payment plans on its enrolment invites), paid
    payments and revenue (payment_log -> user_plan -> invite -> course), new enrolments, enquiries for it
    (audience_response.destination_package_session_id) and how many of those enquirers then enrolled."""
    return _rows(db.execute(text("""
        WITH pk AS (
            SELECT p.id, p.package_name FROM package p JOIN package_institute pi ON pi.package_id = p.id
             WHERE pi.institute_id = :i AND p.status = 'ACTIVE'
        ), price AS (
            SELECT ps.package_id, MIN(pp.actual_price) AS min_price, MAX(pp.actual_price) AS max_price,
                   MAX(pp.currency) AS currency
              FROM package_session_learner_invitation_to_payment_option l
              JOIN enroll_invite ei ON ei.id = l.enroll_invite_id AND ei.institute_id = :i
              JOIN package_session ps ON ps.id = l.package_session_id
              JOIN payment_plan pp ON pp.payment_option_id = l.payment_option_id
             WHERE COALESCE(l.status, '') <> 'DELETED' AND COALESCE(pp.status, '') <> 'DELETED'
               AND pp.actual_price > 0
             GROUP BY ps.package_id
        ), paid AS (
            SELECT DISTINCT pl.id, ps.package_id, pl.payment_amount, pl.currency
              FROM payment_log pl
              JOIN user_plan up ON up.id = pl.user_plan_id
              JOIN enroll_invite ei ON ei.id = up.enroll_invite_id AND ei.institute_id = :i
              JOIN package_session_learner_invitation_to_payment_option l ON l.enroll_invite_id = ei.id
              JOIN package_session ps ON ps.id = l.package_session_id
             WHERE (pl.payment_status = 'PAID' OR pl.status = 'SUCCESS') AND pl.payment_amount > 0
               AND pl.created_at > now() - (CAST(:d AS integer) * interval '1 day')
        ), rev AS (
            SELECT package_id, COUNT(*) AS payments, SUM(payment_amount) AS revenue, MAX(currency) AS currency
              FROM paid GROUP BY package_id
        ), enr AS (
            SELECT ps.package_id, COUNT(DISTINCT s.user_id) AS enrolments
              FROM student_session_institute_group_mapping s JOIN package_session ps ON ps.id = s.package_session_id
             WHERE s.institute_id = :i AND s.created_at > now() - (CAST(:d AS integer) * interval '1 day')
             GROUP BY ps.package_id
        ), leads AS (
            SELECT ps.package_id, COUNT(*) AS leads,
                   COUNT(*) FILTER (WHERE ar.user_id IS NOT NULL AND EXISTS (
                       SELECT 1 FROM student_session_institute_group_mapping s2
                        WHERE s2.user_id = ar.user_id AND s2.institute_id = :i
                          AND s2.created_at >= ar.submitted_at)) AS converted
              FROM audience_response ar
              JOIN audience a ON a.id = ar.audience_id AND a.institute_id = :i
              JOIN package_session ps ON ps.id = ar.destination_package_session_id
             WHERE ar.submitted_at > now() - (CAST(:d AS integer) * interval '1 day')
             GROUP BY ps.package_id
        )
        SELECT pk.id, pk.package_name AS name, price.min_price, price.max_price,
               COALESCE(price.currency, rev.currency) AS currency,
               COALESCE(enr.enrolments, 0) AS enrolments, COALESCE(rev.payments, 0) AS payments,
               COALESCE(rev.revenue, 0) AS revenue, COALESCE(leads.leads, 0) AS leads,
               COALESCE(leads.converted, 0) AS converted
          FROM pk
          LEFT JOIN price ON price.package_id = pk.id LEFT JOIN rev ON rev.package_id = pk.id
          LEFT JOIN enr ON enr.package_id = pk.id LEFT JOIN leads ON leads.package_id = pk.id
         ORDER BY COALESCE(rev.revenue, 0) DESC, COALESCE(enr.enrolments, 0) DESC, COALESCE(leads.leads, 0) DESC
         LIMIT :n
    """), {"i": institute_id, "d": int(since_days), "n": int(limit)}).mappings())


def lead_funnel(db: Session, institute_id: str, since_days: int = 365) -> Dict[str, Any]:
    """All enquiries over `since_days`, how many enquirers then enrolled, by month and by source."""
    total = db.execute(text("""
        SELECT COUNT(*) AS leads,
               COUNT(*) FILTER (WHERE ar.user_id IS NOT NULL AND EXISTS (
                   SELECT 1 FROM student_session_institute_group_mapping s
                    WHERE s.user_id = ar.user_id AND s.institute_id = :i AND s.created_at >= ar.submitted_at)) AS converted
          FROM audience_response ar JOIN audience a ON a.id = ar.audience_id AND a.institute_id = :i
         WHERE ar.submitted_at > now() - (CAST(:d AS integer) * interval '1 day')
    """), {"i": institute_id, "d": int(since_days)}).mappings().first()
    months = db.execute(text("""
        SELECT to_char(date_trunc('month', ar.submitted_at), 'YYYY-MM') AS month, COUNT(*) AS leads
          FROM audience_response ar JOIN audience a ON a.id = ar.audience_id AND a.institute_id = :i
         WHERE ar.submitted_at > now() - (CAST(:d AS integer) * interval '1 day')
         GROUP BY 1 ORDER BY 1
    """), {"i": institute_id, "d": int(since_days)}).fetchall()
    sources = db.execute(text("""
        SELECT ar.source_type AS source, COUNT(*) AS leads
          FROM audience_response ar JOIN audience a ON a.id = ar.audience_id AND a.institute_id = :i
         WHERE ar.submitted_at > now() - (CAST(:d AS integer) * interval '1 day')
         GROUP BY 1 ORDER BY 2 DESC LIMIT 8
    """), {"i": institute_id, "d": int(since_days)}).fetchall()
    t = _row(total) or {}
    return {"leads": int(t.get("leads") or 0), "converted": int(t.get("converted") or 0),
            "by_month": [{"month": m, "leads": int(n)} for m, n in months],
            "by_source": [{"source": src or "UNKNOWN", "leads": int(n)} for src, n in sources]}


def set_strategy(db: Session, agent_id: str, strategy: dict) -> None:
    """The growth plan rides inside brief_json without touching brief_source (an admin's edit stays EDITED)."""
    db.execute(text("""
        UPDATE blog_topic_agent
           SET brief_json = jsonb_set(COALESCE(brief_json, '{}'::jsonb), '{strategy}', CAST(:s AS jsonb)),
               updated_at = now()
         WHERE id = :a
    """), {"s": _j(strategy), "a": agent_id})


def call_objections(db: Session, institute_id: str, since_days: int = 90, limit: int = 120) -> List[str]:
    """Objections leads raised on calls (they name the institutes they compare with)."""
    rows = db.execute(text("""
        SELECT o->>'objection'
          FROM call_intelligence ci,
               jsonb_array_elements(COALESCE(ci.analysis_json->'call_analysis'->'objections', '[]'::jsonb)) o
         WHERE ci.institute_id = :i AND ci.call_started_at > now() - (CAST(:d AS integer) * interval '1 day')
         ORDER BY ci.call_started_at DESC LIMIT :n
    """), {"i": institute_id, "d": int(since_days), "n": int(limit)}).fetchall()
    return [r[0] for r in rows if r[0]]


def institute_courses(db: Session, institute_id: str, limit: int = 40) -> List[Dict[str, Any]]:
    """Published / active courses: what the blog should sell. Long text is cut for the prompt."""
    return _rows(db.execute(text("""
        SELECT p.id, p.package_name AS name, p.comma_separated_tags AS tags,
               LEFT(regexp_replace(COALESCE(p.why_learn, ''), '<[^>]+>', ' ', 'g'), 400) AS why_learn,
               LEFT(regexp_replace(COALESCE(p.who_should_learn, ''), '<[^>]+>', ' ', 'g'), 400) AS who_should_learn,
               LEFT(regexp_replace(COALESCE(p.about_the_course, ''), '<[^>]+>', ' ', 'g'), 600) AS about
          FROM package p JOIN package_institute pi ON pi.package_id = p.id
         WHERE pi.institute_id = :i AND p.status = 'ACTIVE'
         ORDER BY COALESCE(p.is_course_published_to_catalaouge, FALSE) DESC, p.updated_at DESC NULLS LAST
         LIMIT :n
    """), {"i": institute_id, "n": int(limit)}).mappings())


def institute_posts(db: Session, institute_id: str, limit: int = 300,
                    destination_id: Optional[str] = None) -> List[Dict[str, Any]]:
    """Existing catalogue blog posts (not archived): coverage check and REFRESH targets. For a website's
    engine (destination_id) the posts written for that website; for the institute's own engine the posts
    that are not for one website."""
    where = "destination_id = :d" if destination_id else "destination_id IS NULL"
    return _rows(db.execute(text(f"""
        SELECT id, slug, title, category, status, seo_title, LEFT(COALESCE(excerpt, ''), 200) AS excerpt,
               published_at, updated_at
          FROM catalogue_blog_post WHERE institute_id = :i AND status <> 'ARCHIVED' AND {where}
         ORDER BY COALESCE(published_at, updated_at) DESC NULLS LAST LIMIT :n
    """), {"i": institute_id, "n": int(limit), "d": destination_id}).mappings())


def institute_hosts(db: Session, institute_id: str) -> List[str]:
    """The institute's own hosts. Its external blog websites (Blog, Websites) come first: that is where
    its posts are read, so the post's Enquire link points there, and a search result on that site is
    its own page, not a competitor's."""
    rows = db.execute(text("""
        SELECT DISTINCT lower(CASE WHEN subdomain IS NULL OR subdomain = '' OR subdomain = '@' THEN domain
                                   ELSE subdomain || '.' || domain END)
          FROM institute_domain_routing WHERE institute_id = :i AND domain IS NOT NULL
    """), {"i": institute_id}).fetchall()
    external = [d["host"] for d in destination_sites(db, institute_id)]
    return list(dict.fromkeys(external + [r[0] for r in rows if r[0]]))


def post_states(db: Session, institute_id: str, post_ids: Sequence[str]) -> Dict[str, Dict[str, Any]]:
    """Each post as it is NOW (a run records the status at the time it ran; the post may have been
    published, taken down or deleted since): {post_id: {status, slug, published_at}}."""
    ids = [p for p in dict.fromkeys(post_ids) if p]
    if not ids:
        return {}
    rows = _rows(db.execute(text("""
        SELECT id, status, slug, published_at FROM catalogue_blog_post
         WHERE institute_id = :i AND id = ANY(CAST(:ids AS VARCHAR[]))
    """), {"i": institute_id, "ids": ids}).mappings())
    return {r["id"]: r for r in rows}


def topic_signals(db: Session, topic_id: str, limit: int = 80) -> List[Dict[str, Any]]:
    """What the research found that was grouped into this topic: the phrases, questions, threads and news
    (most seen first)."""
    return _rows(db.execute(text("""
        SELECT source, text, url, meta_json, hits FROM blog_topic_signal
         WHERE topic_id = :t ORDER BY hits DESC, last_seen_at DESC LIMIT :n
    """), {"t": topic_id, "n": int(limit)}).mappings())


def post_traffic(db: Session, institute_id: str, post_ids: Sequence[str], days: int = 30,
                 before: int = 0) -> Dict[str, Any]:
    """Readers of these posts in the `days` days ending `before` days ago (0 = up to today), counted
    by the pages that show them (catalogue_blog_post_visit, admin_core V861): {"posts": {post_id:
    {visitors, views, from_search, visitors_7d}}, "daily": [{day, visitors}]}. Empty until that table
    exists."""
    ids = [p for p in dict.fromkeys(post_ids) if p]
    if not ids or not db.execute(text("SELECT to_regclass('catalogue_blog_post_visit') IS NOT NULL")).scalar():
        return {"posts": {}, "daily": []}
    params = {"i": institute_id, "ids": ids, "d": int(days) + int(before), "b": int(before)}
    rows = _rows(db.execute(text("""
        SELECT v.post_id, COUNT(*) AS visitors, SUM(v.views) AS views,
               COUNT(*) FILTER (WHERE v.from_search) AS from_search,
               COUNT(*) FILTER (WHERE v.day > CURRENT_DATE - 7) AS visitors_7d
          FROM catalogue_blog_post_visit v
          JOIN catalogue_blog_post p ON p.id = v.post_id AND p.institute_id = :i
         WHERE v.post_id = ANY(CAST(:ids AS VARCHAR[])) AND v.day > CURRENT_DATE - CAST(:d AS integer)
           AND v.day <= CURRENT_DATE - CAST(:b AS integer)
         GROUP BY v.post_id
    """), params).mappings())
    daily = _rows(db.execute(text("""
        SELECT v.day, COUNT(*) AS visitors
          FROM catalogue_blog_post_visit v
          JOIN catalogue_blog_post p ON p.id = v.post_id AND p.institute_id = :i
         WHERE v.post_id = ANY(CAST(:ids AS VARCHAR[])) AND v.day > CURRENT_DATE - CAST(:d AS integer)
           AND v.day <= CURRENT_DATE - CAST(:b AS integer)
         GROUP BY v.day ORDER BY v.day
    """), params).mappings())
    return {"posts": {r["post_id"]: {k: int(r[k] or 0) for k in ("visitors", "views", "from_search", "visitors_7d")}
                      for r in rows},
            "daily": [{"day": str(r["day"]), "visitors": int(r["visitors"] or 0)} for r in daily]}


def destination_sites(db: Session, institute_id: str, destination_id: Optional[str] = None,
                      active_only: bool = True) -> List[Dict[str, Any]]:
    """External blog websites of the institute (one with destination_id): [{id, name, blog_url, host,
    path, root}], path without a trailing slash ('' when the blog is the site root). Empty until admin_core's
    V856 has run."""
    if not db.execute(text("SELECT to_regclass('catalogue_blog_destination') IS NOT NULL")).scalar():
        return []
    rows = _rows(db.execute(text(f"""
        SELECT id, name, blog_url FROM catalogue_blog_destination
         WHERE institute_id = :i {"AND status = 'ACTIVE'" if active_only else ""}
           {"AND id = :d" if destination_id else ""}
         ORDER BY created_at
    """), {"i": institute_id, "d": destination_id}).mappings())
    out: List[Dict[str, Any]] = []
    for r in rows:
        u = urlparse(r["blog_url"] or "")
        if u.scheme in ("http", "https") and u.hostname:
            host = u.hostname.lower()
            out.append({"id": r["id"], "name": r.get("name"), "blog_url": r["blog_url"].rstrip("/"),
                        "host": host[4:] if host.startswith("www.") else host,
                        "path": u.path.rstrip("/"), "root": f"{u.scheme}://{u.netloc}"})
    return out


def call_questions(db: Session, institute_id: str, since_days: int = 30, limit: int = 400) -> List[str]:
    """Questions and objections leads raised on analysed calls (text only, no ids)."""
    rows = db.execute(text("""
        SELECT q.value AS q FROM call_intelligence ci,
               jsonb_array_elements(COALESCE(ci.analysis_json->'call_analysis'->'questions_by_lead', '[]'::jsonb)) q
         WHERE ci.institute_id = :i AND ci.call_started_at > now() - (CAST(:d AS integer) * interval '1 day')
        UNION ALL
        SELECT o.value->'objection' FROM call_intelligence ci,
               jsonb_array_elements(COALESCE(ci.analysis_json->'call_analysis'->'objections', '[]'::jsonb)) o
         WHERE ci.institute_id = :i AND ci.call_started_at > now() - (CAST(:d AS integer) * interval '1 day')
        LIMIT :n
    """), {"i": institute_id, "d": int(since_days), "n": int(limit)}).fetchall()
    out = []
    for (v,) in rows:
        if isinstance(v, str):
            out.append(v)
        elif isinstance(v, dict) and v.get("question"):
            out.append(str(v["question"]))
    return out


def chat_questions(db: Session, institute_id: str, since_days: int = 30, limit: int = 400) -> List[str]:
    """What site visitors asked the site assistant (user turns only)."""
    rows = db.execute(text("""
        SELECT LEFT(m.content, 300) FROM site_assistant_message m
          JOIN site_assistant_conversation c ON c.id = m.conversation_id
         WHERE c.institute_id = :i AND m.role = 'user' AND c.channel <> 'PREVIEW'
           AND m.created_at > now() - (CAST(:d AS integer) * interval '1 day')
         ORDER BY m.created_at DESC LIMIT :n
    """), {"i": institute_id, "d": int(since_days), "n": int(limit)}).fetchall()
    return [r[0] for r in rows if r[0]]


__all__ = [n for n in dir() if not n.startswith("_")]
