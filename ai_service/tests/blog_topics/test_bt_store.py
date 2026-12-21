"""Blog topic researcher store against real Postgres: the REAL V851 file plus stubs of the admin_core
tables it reads. Uses the Lead Agent tests' server (AI_LIMITS_PG_URL or pgserver); skips without one."""
from __future__ import annotations

import sys
import uuid
from datetime import date
from pathlib import Path

import pytest
from sqlalchemy import create_engine, text
from sqlalchemy.orm import sessionmaker

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[1]))
sys.path.insert(0, str(HERE.parent / "lead_agent"))

STUBS = """
CREATE TABLE institutes (id VARCHAR(255) PRIMARY KEY, name VARCHAR(255), type VARCHAR(64), country VARCHAR(64),
                         admin_portal_base_url VARCHAR(255),
                         state VARCHAR(64), city VARCHAR(64), website_url VARCHAR(255), address_line TEXT,
                         pin_code VARCHAR(16), board VARCHAR(64), affiliation_number VARCHAR(64),
                         staff_strength INT, school_strength INT, founded_date TIMESTAMP, description TEXT,
                         cover_text_json TEXT);
CREATE TABLE course_catalogue (id VARCHAR(255) PRIMARY KEY, catalogue_json TEXT, status VARCHAR(255),
                               tag_name VARCHAR(255), updated_at TIMESTAMP DEFAULT now());
CREATE TABLE catalogue_institute_mapping (id VARCHAR(255) PRIMARY KEY, course_catalogue VARCHAR(255),
                                          institute_id VARCHAR(255), status VARCHAR(255), is_default BOOLEAN);
CREATE TABLE audience (id VARCHAR(50) PRIMARY KEY, institute_id VARCHAR(50), campaign_name VARCHAR(255));
CREATE TABLE audience_response (id VARCHAR(50) PRIMARY KEY, audience_id VARCHAR(50), source_type VARCHAR(50),
                                submitted_at TIMESTAMP DEFAULT now(), user_id VARCHAR(50),
                                destination_package_session_id VARCHAR(255));
CREATE TABLE package_session (id VARCHAR(255) PRIMARY KEY, package_id VARCHAR(255), status VARCHAR(255));
CREATE TABLE enroll_invite (id VARCHAR(255) PRIMARY KEY, institute_id VARCHAR(255), status VARCHAR(255));
CREATE TABLE package_session_learner_invitation_to_payment_option (
    id VARCHAR(255) PRIMARY KEY, enroll_invite_id VARCHAR(255), package_session_id VARCHAR(255),
    payment_option_id VARCHAR(255), status VARCHAR(255));
CREATE TABLE payment_plan (id VARCHAR(255) PRIMARY KEY, payment_option_id VARCHAR(255), actual_price FLOAT8,
                           currency VARCHAR(255), status VARCHAR(255));
CREATE TABLE user_plan (id VARCHAR(255) PRIMARY KEY, user_id VARCHAR(255), enroll_invite_id VARCHAR(255));
CREATE TABLE payment_log (id VARCHAR(255) PRIMARY KEY, user_plan_id VARCHAR(255), payment_amount FLOAT8,
                          currency VARCHAR(255), status VARCHAR(255), payment_status VARCHAR(255),
                          created_at TIMESTAMP DEFAULT now());
CREATE TABLE student_session_institute_group_mapping (id VARCHAR PRIMARY KEY, user_id VARCHAR(255),
                                                      package_session_id VARCHAR(255), institute_id VARCHAR(255),
                                                      created_at TIMESTAMP DEFAULT now());
CREATE TABLE custom_fields (id VARCHAR(36) PRIMARY KEY, field_key VARCHAR(100), field_name VARCHAR(255));
CREATE TABLE custom_field_values (id VARCHAR(255) PRIMARY KEY, custom_field_id VARCHAR(255), source_type VARCHAR(255),
                                  source_id VARCHAR(255), value TEXT);
CREATE TABLE package (id VARCHAR(255) PRIMARY KEY, package_name VARCHAR(255), status VARCHAR(32),
                      comma_separated_tags TEXT, why_learn TEXT, who_should_learn TEXT, about_the_course TEXT,
                      is_course_published_to_catalaouge BOOLEAN, updated_at TIMESTAMP);
CREATE TABLE package_institute (id VARCHAR(255) PRIMARY KEY, package_id VARCHAR(255), institute_id VARCHAR(255));
CREATE TABLE catalogue_blog_post (id VARCHAR(36) PRIMARY KEY, institute_id VARCHAR(36), slug VARCHAR(191),
                                  title VARCHAR(255), category VARCHAR(128), status VARCHAR(32), seo_title VARCHAR(255),
                                  excerpt TEXT, published_at TIMESTAMP, updated_at TIMESTAMP);
CREATE TABLE institute_domain_routing (id VARCHAR(255) PRIMARY KEY, domain VARCHAR(255), subdomain VARCHAR(255),
                                       institute_id VARCHAR(255));
CREATE TABLE call_intelligence (id VARCHAR(36) PRIMARY KEY, institute_id VARCHAR(36), call_started_at TIMESTAMP,
                                analysis_json JSONB);
CREATE TABLE site_assistant_conversation (id VARCHAR(36) PRIMARY KEY, institute_id VARCHAR(255), channel VARCHAR(16));
CREATE TABLE site_assistant_message (id BIGSERIAL PRIMARY KEY, conversation_id VARCHAR(36), role VARCHAR(16),
                                     content TEXT, created_at TIMESTAMPTZ DEFAULT now());
CREATE TABLE ai_use_case_catalog (
    use_case VARCHAR(64) PRIMARY KEY, feature_group VARCHAR(48) NOT NULL, label VARCHAR(128) NOT NULL,
    label_template VARCHAR(255), count_unit_label VARCHAR(32), model_use_case VARCHAR(64),
    legacy_request_types TEXT[] NOT NULL DEFAULT '{}', tool_keys TEXT[] NOT NULL DEFAULT '{}',
    capability_key VARCHAR(64), default_surface VARCHAR(24), actor_kind VARCHAR(16), unit_kind VARCHAR(16),
    plan_eligible BOOLEAN, limit_eligible BOOLEAN, reserve_on_authorize BOOLEAN, intentionally_separate BOOLEAN,
    display_order INT, updated_by VARCHAR(255));
"""
INST = "inst-bt"


@pytest.fixture(scope="module")
def factory():
    from la_pg import _db_url, _server_url, migration_sql

    base = _server_url()
    if not base:
        pytest.skip("no Postgres: set AI_LIMITS_PG_URL / AI_LIMITS_PGDATA or install pgserver")
    name = f"bt_{uuid.uuid4().hex[:10]}"
    admin = create_engine(base, isolation_level="AUTOCOMMIT", future=True)
    with admin.connect() as c:
        c.execute(text(f'CREATE DATABASE "{name}"'))
    engine = create_engine(_db_url(base, name), future=True)
    with engine.begin() as c:
        c.exec_driver_sql(STUBS)
    with engine.begin() as c:  # V851 as Flyway runs it, twice: it must be idempotent
        c.exec_driver_sql(migration_sql("V851"))
    with engine.begin() as c:
        c.exec_driver_sql(migration_sql("V851"))
    f = sessionmaker(bind=engine, future=True, expire_on_commit=False)
    from app.services.blog_topics import db as btdb
    btdb.use_sessionmaker(f)
    yield f
    btdb.use_sessionmaker(None)
    engine.dispose()
    with admin.connect() as c:
        c.execute(text(f'DROP DATABASE IF EXISTS "{name}" WITH (FORCE)'))
    admin.dispose()


def test_catalog_row_seeded(factory):
    with factory() as db:
        assert db.execute(text("SELECT label FROM ai_use_case_catalog WHERE use_case = 'blog_topics'")).scalar() \
            == "Blog topic researcher"


def test_agent_lifecycle_lease_signals_topics(factory):
    from app.services.blog_topics import store

    with factory() as db:
        a = store.create_agent(db, INST, "u1", None, 12)
        again = store.create_agent(db, INST, "u1", None, None)
        assert again["id"] == a["id"] and float(a["monthly_usd_cap"]) == 12
        assert a["settings_json"]["sweep_hour"] == 1
        db.commit()

        got = store.claim_next_agent(db, institutes=[INST], owner="w1", min_interval_s=0)
        assert got["id"] == a["id"]
        assert store.claim_next_agent(db, institutes=None, owner="w2", min_interval_s=0) is None
        assert store.renew_tick(db, a["id"], "w1") and not store.renew_tick(db, a["id"], "w2")
        store.release_tick(db, a["id"], "w1")
        store.force_tick(db, a["id"], ["daily"])
        assert store.get_agent(db, INST)["cursor_json"]["force"] == ["daily"]

        sig = [{"source": "paa", "text": "Is NEET hard?"}, {"source": "paa", "text": "is neet  hard"},
               {"source": "call", "text": "fees for dropper batch"}, {"source": "paa", "text": "x"}]
        assert store.add_signals(db, a["id"], sig) == 2
        rows = store.unclustered(db, a["id"], 10)
        assert rows[0]["hits"] == 2 and len(rows) == 2

        topic = {"title": "Is NEET hard?", "primary_keyword": "is neet hard", "format": "HOW_TO",
                 "intent": "INFORMATIONAL", "buyer_fit": 1, "kind": "NEW",
                 "evidence": {"signals": [{"source": "paa", "text": "Is NEET hard?"}], "sources": {"paa": 1}}}
        tid, created = store.upsert_topic(db, a, topic)
        assert created

        # Generate on a suggestion takes it once; a second click is refused; reopen clears the draft
        other, _ = store.upsert_topic(db, a, {**topic, "primary_keyword": "neet fees", "format": "COMPARISON",
                                              "plan": {"competitors": ["Allen"]}})
        t, moved = store.use_topic(db, other, INST, user_id="u2", post_id="draft-1")
        assert moved and t["status"] == "IN_DRAFT" and t["post_id"] == "draft-1"
        assert t["plan_json"] == {"competitors": ["Allen"]}
        assert store.use_topic(db, other, INST, user_id="u3", post_id=None)[1] is False
        assert [x["id"] for x in store.list_topics(db, a["id"], statuses=["SUGGESTED", "ACCEPTED"], kind=None,
                                                   limit=10, offset=0)] == [tid]
        assert store.decide_topic(db, other, INST, status="SUGGESTED", user_id="u1")["post_id"] is None
        store.decide_topic(db, other, INST, status="WRITTEN", user_id="u1", post_id="post-1")
        assert store.get_topic(db, other, INST)["post_id"] == "post-1"
        store.mark_clustered(db, [r["id"] for r in rows], tid)
        assert store.unclustered(db, a["id"], 10) == []
        tid2, created2 = store.upsert_topic(db, a, {**topic, "title": "Is NEET Hard? (2027)"})
        assert tid2 == tid and not created2
        t = store.get_topic(db, tid, INST)
        assert t["title"] == "Is NEET Hard? (2027)" and len(t["evidence_json"]["signals"]) == 2

        store.decide_topic(db, tid, INST, status="REJECTED", user_id="u1", reason="not our audience")
        store.upsert_topic(db, a, {**topic, "title": "changed"})
        t = store.get_topic(db, tid, INST)
        assert t["status"] == "REJECTED" and t["title"] == "Is NEET Hard? (2027)"
        assert store.get_topic(db, tid, "other-inst") is None
        assert any(p["reject_reason"] == "not our audience" for p in store.topics_for_prompt(db, a["id"]))

        store.set_metrics(db, tid, {"volume": 10})
        store.set_score(db, tid, 55.5, {"parts": {}})
        assert store.count_topics(db, a["id"]) == {"REJECTED": 1, "WRITTEN": 1}

        store.bump_day(db, a["id"], date.today(), signals=2, cost_usd=0.5)
        store.bump_day(db, a["id"], date.today(), cost_usd=0.25)
        assert store.month_cost(db, a["id"], date.today().replace(day=1)) == pytest.approx(0.75)

        assert store.new_competitor_urls(db, a["id"], "rival.in", [{"url": "https://rival.in/a"}]) == []
        assert store.new_competitor_urls(db, a["id"], "rival.in",
                                         [{"url": "https://rival.in/a"}, {"url": "https://rival.in/b"}]) \
            == ["https://rival.in/b"]

        store.put_cache(db, key="k", provider="serper", kind="serp", query="q", results={"a": 1})
        assert store.cached(db, "k", "serp") == {"a": 1}
        db.commit()


def test_find_job_one_at_a_time_and_cursor_keeps_it(factory):
    from app.services.blog_topics import store

    with factory() as db:
        a = store.create_agent(db, "inst-find", "u1")
        assert a["settings_json"] == {"tz": "Asia/Kolkata", "sweep_hour": 1}
        job = {"id": "j1", "status": "running", "step": "brief", "started_at": "2999-01-01T00:00:00+00:00"}
        assert store.claim_find(db, a["id"], job) is None
        # a second press while it runs gets the running job back
        assert store.claim_find(db, a["id"], {**job, "id": "j2"})["id"] == "j1"
        store.set_find(db, a["id"], "j1", {"step": "group"})
        store.set_find(db, a["id"], "j-other", {"step": "nope"})  # only the current job is written
        store.set_cursor(db, a["id"], {"ac_seed": 3, "find": {"id": "stale"}})
        f = store.get_find(db, a["id"])
        assert f["id"] == "j1" and f["step"] == "group"
        assert store.get_agent(db, "inst-find")["cursor_json"]["ac_seed"] == 3
        store.set_find(db, a["id"], "j1", {"status": "done", "topic_id": "t1"})
        assert store.claim_find(db, a["id"], {**job, "id": "j3"}) is None
        db.commit()


def test_course_economics_and_funnel(factory):
    from app.services.blog_topics import store

    I = "inst-biz"
    with factory() as db:
        db.execute(text("INSERT INTO package VALUES ('pd', 'Dropper', 'ACTIVE', '', '', '', '', TRUE, now()), "
                        "('pc', 'Crash', 'ACTIVE', '', '', '', '', TRUE, now())"))
        db.execute(text("INSERT INTO package_institute VALUES ('x1', 'pd', :i), ('x2', 'pc', :i)"), {"i": I})
        db.execute(text("INSERT INTO package_session VALUES ('sd', 'pd', 'ACTIVE'), ('sc', 'pc', 'ACTIVE')"))
        db.execute(text("INSERT INTO enroll_invite VALUES ('ei', :i, 'ACTIVE')"), {"i": I})
        db.execute(text("INSERT INTO package_session_learner_invitation_to_payment_option VALUES "
                        "('l1', 'ei', 'sd', 'po', 'ACTIVE')"))
        db.execute(text("INSERT INTO payment_plan VALUES ('pp1', 'po', 40000, 'INR', 'ACTIVE'), "
                        "('pp2', 'po', 50000, 'INR', 'ACTIVE'), ('pp3', 'po', 0, 'INR', 'ACTIVE')"))
        db.execute(text("INSERT INTO user_plan VALUES ('up1', 'u1', 'ei'), ('up2', 'u2', 'ei')"))
        db.execute(text("INSERT INTO payment_log (id, user_plan_id, payment_amount, currency, status, payment_status) "
                        "VALUES ('pay1', 'up1', 45000, 'INR', 'SUCCESS', 'PAID'), "
                        "('pay2', 'up2', 45000, 'INR', 'FAILED', 'FAILED')"))
        db.execute(text("INSERT INTO audience VALUES ('aud', :i, 'Dropper enquiry')"), {"i": I})
        db.execute(text("INSERT INTO audience_response (id, audience_id, source_type, submitted_at, user_id, "
                        "destination_package_session_id) VALUES "
                        "('q1', 'aud', 'WEBSITE', now() - interval '10 days', 'u1', 'sd'), "
                        "('q2', 'aud', 'GOOGLE_ADS', now() - interval '10 days', NULL, 'sd'), "
                        "('q3', 'aud', 'WEBSITE', now() - interval '10 days', 'u9', 'sd')"))
        db.execute(text("INSERT INTO student_session_institute_group_mapping VALUES "
                        "('s1', 'u1', 'sd', :i, now() - interval '5 days'), "
                        "('s2', 'u9', 'sd', :i, now() - interval '30 days')"), {"i": I})
        rows = {r["id"]: r for r in store.course_economics(db, I)}
        d = rows["pd"]
        assert (d["min_price"], d["max_price"], d["currency"]) == (40000, 50000, "INR")
        assert (d["payments"], d["revenue"], d["enrolments"]) == (1, 45000, 2)
        # u1 enrolled after enquiring; u9 enrolled before (not a conversion); q2 has no user
        assert (d["leads"], d["converted"]) == (3, 1)
        assert rows["pc"]["revenue"] == 0 and rows["pc"]["min_price"] is None
        f = store.lead_funnel(db, I)
        assert (f["leads"], f["converted"]) == (3, 1)
        assert f["by_source"][0] == {"source": "WEBSITE", "leads": 2} and len(f["by_month"]) >= 1
        a = store.create_agent(db, I, "u")
        store.set_strategy(db, a["id"], {"summary": "s"})
        assert store.get_agent(db, I)["brief_json"] == {"strategy": {"summary": "s"}}
        db.rollback()


def test_write_and_engine_jobs_runs_and_cursor(factory):
    from app.services.blog_topics import store

    with factory() as db:
        a = store.create_agent(db, "inst-eng", "u1")
        job = {"id": "w1", "status": "running", "step": "research", "started_at": "2999-01-01T00:00:00+00:00"}
        assert store.claim_job(db, a["id"], "write", job) is None
        assert store.claim_job(db, a["id"], "write", {**job, "id": "w2"})["id"] == "w1"
        # a write going does not block a find or an engine run
        assert store.claim_job(db, a["id"], "find", {**job, "id": "f1"}) is None
        store.set_job(db, a["id"], "write", "w1", {"status": "done", "post": {"title": "T", "error": None}})
        store.update_agent(db, a["id"], settings={"engine": {"enabled": True, "run_hour": 2}})
        store.add_engine_run(db, a["id"], {"id": "r1", "day": "2026-12-20", "status": "drafted"})
        store.add_engine_run(db, a["id"], {"id": "r2", "day": "2026-12-21", "status": "failed"})
        store.update_engine_run(db, a["id"], "r1", {"status": "published"})
        store.set_cursor(db, a["id"], {"ac_seed": 2, "engine": {"runs": []}})  # never clobbers jobs or engine
        cur = store.get_agent(db, "inst-eng")["cursor_json"]
        assert cur["ac_seed"] == 2 and cur["write"]["post"] == {"title": "T", "error": None}
        assert cur["find"]["id"] == "f1"
        assert [r["id"] for r in cur["engine"]["runs"]] == ["r2", "r1"] and cur["engine"]["runs"][1]["status"] == "published"
        assert cur["engine"]["last_run_day"] == "2026-12-21"
        for i in range(70):
            store.add_engine_run(db, a["id"], {"id": f"x{i}", "day": "2026-12-22"})
        assert len(store.get_agent(db, "inst-eng")["cursor_json"]["engine"]["runs"]) == 60
        assert [x["id"] for x in store.engine_agents(db)] == [a["id"]]
        for i in range(12):
            store.keep_context(db, a["id"], {"id": f"c{i}", "brief": {"summary": str(i)}}, keep=10)
        store.set_cursor(db, a["id"], {"ac_seed": 1})  # never clobbers the kept contexts
        kept = store.get_agent(db, "inst-eng")["cursor_json"]["contexts"]
        assert [c["id"] for c in kept][:2] == ["c11", "c10"] and len(kept) == 10
        assert store.claim_job(db, a["id"], "context", {**job, "id": "ctx1"}) is None
        with pytest.raises(ValueError):
            store.claim_job(db, a["id"], "nope", job)
        db.commit()


def test_readers_of_institute_data(factory):
    from app.services.blog_topics import store

    with factory() as db:
        db.execute(text("INSERT INTO institutes (id, name, country, city, board, description) VALUES "
                        "(:i, 'Inst', 'India', 'Indore', 'CBSE', '<p>Since 2009</p>')"), {"i": INST})
        db.execute(text("""INSERT INTO course_catalogue (id, catalogue_json, status) VALUES
            ('cc1', '{"title": "Live site"}', 'ACTIVE'), ('cc2', '{"title": "Deleted"}', 'DELETED')"""))
        db.execute(text("INSERT INTO catalogue_institute_mapping VALUES ('m1', 'cc1', :i, 'ACTIVE', TRUE), "
                        "('m2', 'cc2', :i, 'ACTIVE', FALSE)"), {"i": INST})
        db.execute(text("INSERT INTO audience VALUES ('a1', :i, 'NEET 2027 enquiry'), ('a2', :i, 'Old')"), {"i": INST})
        db.execute(text("INSERT INTO audience_response (id, audience_id, source_type, submitted_at) VALUES "
                        "('r1', 'a1', 'WEBSITE', now()), ('r2', 'a1', 'WEBSITE', now()), "
                        "('r3', 'a2', 'WEBSITE', now() - interval '400 days')"))
        db.execute(text("INSERT INTO custom_fields VALUES ('f1', 'city', 'City'), ('f2', 'phone', 'Phone')"))
        db.execute(text("INSERT INTO custom_field_values VALUES "
                        "('v1', 'f1', 'AUDIENCE_RESPONSE', 'r1', ' indore '), ('v2', 'f1', 'AUDIENCE_RESPONSE', 'r2', 'Indore'), "
                        "('v3', 'f2', 'AUDIENCE_RESPONSE', 'r1', '9999999999'), ('v4', 'f1', 'AUDIENCE_RESPONSE', 'r3', 'Bhopal')"))
        db.execute(text("INSERT INTO package VALUES ('p1', 'NEET 2027', 'ACTIVE', 'neet,biology', '<b>Rank</b>', "
                        "'droppers', 'about', TRUE, now())"))
        db.execute(text("INSERT INTO package_institute VALUES ('pi1', 'p1', :i)"), {"i": INST})
        db.execute(text("INSERT INTO catalogue_blog_post (id, institute_id, slug, title, status) VALUES "
                        "('b1', :i, 's', 'NEET guide', 'PUBLISHED'), ('b2', :i, 's2', 'old', 'ARCHIVED')"), {"i": INST})
        db.execute(text("INSERT INTO institute_domain_routing VALUES ('d1', 'myinst.in', 'learn', :i)"), {"i": INST})
        db.execute(text("""INSERT INTO call_intelligence VALUES ('c1', :i, now(),
            '{"call_analysis": {"questions_by_lead": ["What are the fees?"],
                                "objections": [{"objection": "Too costly", "handled": true}]}}')"""), {"i": INST})
        db.execute(text("INSERT INTO site_assistant_conversation VALUES ('v1', :i, 'HOSTED'), ('v2', :i, 'PREVIEW')"),
                   {"i": INST})
        db.execute(text("INSERT INTO site_assistant_message (conversation_id, role, content) VALUES "
                        "('v1', 'user', 'Is there a hostel?'), ('v1', 'assistant', 'yes'), ('v2', 'user', 'test')"))
        assert store.institute_courses(db, INST)[0]["why_learn"].strip() == "Rank"
        assert [p["id"] for p in store.institute_posts(db, INST)] == ["b1"]
        assert store.institute_hosts(db, INST) == ["learn.myinst.in"]
        assert sorted(store.call_questions(db, INST)) == ["Too costly", "What are the fees?"]
        assert store.chat_questions(db, INST) == ["Is there a hostel?"]
        prof = store.institute_profile(db, INST)
        assert prof["city"] == "Indore" and prof["board"] == "CBSE" and prof["description"] == " Since 2009 "
        assert store.website_json(db, INST) == ['{"title": "Live site"}']
        assert store.lead_campaigns(db, INST) == [{"name": "NEET 2027 enquiry", "leads": 2}]
        assert store.lead_cities(db, INST) == [{"city": "Indore", "leads": 2}]
        assert store.call_objections(db, INST) == ["Too costly"]
        db.rollback()
