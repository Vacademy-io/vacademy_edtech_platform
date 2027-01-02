"""Shared REAL-Postgres scaffolding for the group AI class tests.

`scratch_database()` makes a scratch database with the real V866 on top of
the real definitions of ai_tool_pricing (V321) and ai_use_case_catalog
(V586), the teaching-plan tables, and stubs of the live-class and course
tables with their V1 column types. Driver: psycopg 3, as in production.

Needs AI_LIMITS_PG_URL (a throwaway Postgres 16 server; the scratch database
is created and dropped). Callers are skipped otherwise.
"""
import os
import re
import uuid
from contextlib import contextmanager
from datetime import datetime, timedelta
from pathlib import Path
from zoneinfo import ZoneInfo

import pytest
from sqlalchemy import create_engine, text
from sqlalchemy.orm import sessionmaker

from app.models.teaching_plan import TeachingConcept, TeachingMedia, TeachingPlan, TeachingTopic

MIGRATIONS = Path(__file__).resolve().parents[2] / "admin_core_service/src/main/resources/db/migration"
INSTITUTE, OTHER_INSTITUTE = "inst-1", "inst-2"
BATCH = "batch-1"

STUBS = """
CREATE TABLE live_session (
    id varchar(255) PRIMARY KEY, title varchar(255), status varchar(20), link_type varchar(255),
    institute_id varchar(255), timezone varchar(100), bbb_config_json text);
CREATE TABLE session_schedules (
    id varchar(255) PRIMARY KEY,
    session_id varchar(255) NOT NULL REFERENCES live_session (id) ON DELETE CASCADE,
    meeting_date date, start_time time, last_entry_time time, link_type varchar(255), status varchar(50));
CREATE TABLE live_session_participants (
    id varchar(255) PRIMARY KEY DEFAULT gen_random_uuid(), session_id varchar(255) NOT NULL,
    source_type varchar(20) NOT NULL, source_id varchar(255) NOT NULL);
CREATE TABLE student_session_institute_group_mapping (
    id varchar(255) PRIMARY KEY DEFAULT gen_random_uuid(), user_id varchar(255), package_session_id varchar(255),
    institute_id varchar(255), status varchar(50));
CREATE TABLE student (id varchar(255) PRIMARY KEY DEFAULT gen_random_uuid(), user_id varchar(255), full_name varchar(255));
CREATE TABLE slide (id varchar(255) PRIMARY KEY, title varchar(255), source_type varchar(50), status varchar(50),
                    source_id varchar(255));
CREATE TABLE document_slide (id varchar(255) PRIMARY KEY, type varchar(50));
CREATE TABLE package_institute (id varchar(255) PRIMARY KEY DEFAULT gen_random_uuid(), package_id varchar(255),
                                institute_id varchar(255));
CREATE TABLE package (id varchar(255) PRIMARY KEY, package_name varchar(255), course_setting text);
CREATE TABLE package_session (id varchar(255) PRIMARY KEY, package_id varchar(255));
"""


def create_table_sql(migration: str, table: str) -> str:
    """The real CREATE TABLE of `table`, cut out of its Flyway file."""
    body = next(MIGRATIONS.glob(f"{migration}__*.sql")).read_text(encoding="utf-8")
    m = re.search(rf"CREATE TABLE IF NOT EXISTS {table} \(.*?\n\);", body, re.S)
    assert m, f"{table} not found in {migration}"
    return m.group(0)


def v866_sql() -> str:
    return next(MIGRATIONS.glob("V866__*.sql")).read_text(encoding="utf-8")


def v869_sql() -> str:
    """Topics and quizzes written on the schedule screen (tutor_class_item)."""
    return next(MIGRATIONS.glob("V870__*.sql")).read_text(encoding="utf-8")




def scratch_database():
    """A sessionmaker on a fresh scratch database (`.engine`, `.close()`).
    Skips the calling test when no Postgres is configured."""
    base = os.environ.get("AI_LIMITS_PG_URL")
    if not base:
        pytest.skip("set AI_LIMITS_PG_URL to run on a throwaway Postgres")
    name = f"tc_{uuid.uuid4().hex[:10]}"
    admin = create_engine(base, isolation_level="AUTOCOMMIT", future=True)
    with admin.connect() as c:
        c.execute(text(f'CREATE DATABASE "{name}"'))
    head, _, tail = base.rpartition("/")
    url = f"{head}/{name}" + ("?" + tail.split("?", 1)[1] if "?" in tail else "")
    engine = create_engine(url, pool_size=20, max_overflow=10, future=True)

    def close():
        engine.dispose()
        with admin.connect() as c:
            c.execute(text(f'DROP DATABASE IF EXISTS "{name}" WITH (FORCE)'))
        admin.dispose()
    try:
        with engine.begin() as c:
            c.exec_driver_sql(STUBS)
            c.exec_driver_sql(create_table_sql("V321", "ai_tool_pricing"))
            c.exec_driver_sql(create_table_sql("V586", "ai_use_case_catalog"))
        for table in (TeachingPlan, TeachingTopic, TeachingConcept, TeachingMedia):
            table.__table__.create(engine)
        with engine.begin() as c:                      # one transaction, as Flyway runs a file
            c.exec_driver_sql(v866_sql())
        with engine.begin() as c:
            c.exec_driver_sql(v869_sql())
            c.exec_driver_sql(next(MIGRATIONS.glob("V873__*.sql")).read_text(encoding="utf-8"))
            c.exec_driver_sql("CREATE TABLE tutor_tts_cache (cache_key varchar(64) PRIMARY KEY, url text NOT NULL)")
    except BaseException:
        close()
        raise
    factory = sessionmaker(bind=engine, future=True, expire_on_commit=False)
    factory.engine, factory.close = engine, close
    return factory


def scope(factory):
    """`db_session()` for the code under test, on the scratch database."""
    @contextmanager
    def scratch():
        s = factory()
        try:
            yield s
            s.commit()
        except Exception:
            s.rollback()
            raise
        finally:
            s.close()
    return scratch


def new_id(prefix: str) -> str:
    return f"{prefix}-{uuid.uuid4().hex[:10]}"


def make_session(db, *, starts_in=timedelta(minutes=-1), length=timedelta(minutes=40), tz="Asia/Kolkata",
                 link_type="ai_class", schedule_link_type=None, status="LIVE", schedule_status="LIVE",
                 institute=INSTITUTE, title="Forces and motion", batch=BATCH):
    """A live session with one occurrence, `starts_in` from now. Returns (live session id, schedule id)."""
    ls, ss = new_id("ls"), new_id("ss")
    local = datetime.now(ZoneInfo(tz)).replace(microsecond=0) + starts_in
    db.execute(text("INSERT INTO live_session (id, title, status, link_type, institute_id, timezone) "
                    "VALUES (:id, :t, :s, :l, :i, :tz)"),
               {"id": ls, "t": title, "s": status, "l": link_type, "i": institute, "tz": tz})
    db.execute(text("INSERT INTO session_schedules (id, session_id, meeting_date, start_time, last_entry_time, link_type, status) "
                    "VALUES (:id, :ls, :d, :st, :le, :l, :s)"),
               {"id": ss, "ls": ls, "d": local.date(), "st": local.time(), "le": (local + length).time(),
                "l": schedule_link_type, "s": schedule_status})
    if batch:
        db.execute(text("INSERT INTO live_session_participants (session_id, source_type, source_id) VALUES (:s, 'BATCH', :b)"),
                   {"s": ls, "b": batch})
    db.commit()
    return ls, ss


def make_lesson(db, *, topics=2, concepts=2, language="en", institute=INSTITUTE, version=1, slide_id=None,
                status="READY", say_chars=140):
    """A slide with a prepared teaching plan. Returns (slide id, plan id)."""
    slide_id = slide_id or new_id("slide")
    if db.execute(text("SELECT 1 FROM slide WHERE id = :s"), {"s": slide_id}).first() is None:
        db.execute(text("INSERT INTO slide (id, title, source_type, status) VALUES (:s, :t, 'DOCUMENT', 'PUBLISHED')"),
                   {"s": slide_id, "t": f"Lesson {slide_id[-4:]}"})
    plan = TeachingPlan(id=new_id("plan"), slide_id=slide_id, institute_id=institute, version=version,
                        content_hash="h", language=language, status=status, objectives_json=["Know it"],
                        raw_plan_json={"extras": {"summary_say": ["That was the topic."] * topics}})
    db.add(plan)
    db.flush()
    for ti in range(topics):
        topic = TeachingTopic(id=new_id("topic"), plan_id=plan.id, slide_id=slide_id, topic_order=ti,
                              title=f"Topic {ti + 1}", summary_ops_json=[])
        db.add(topic)
        db.flush()
        for ci in range(concepts):
            db.add(TeachingConcept(
                id=new_id("concept"), topic_id=topic.id, plan_id=plan.id, concept_order=ci, title=f"Idea {ti + 1}.{ci + 1}",
                concept_tags=[], board_ops_json=[{"op": "text", "text": f"Idea {ti + 1}.{ci + 1}"}], board_html="",
                say=("This is what the idea means. " * 10)[:say_chars],
                check_json={"type": "mcq", "prompt": "Which one is right?", "options": ["This one", "That one", "Neither"],
                            "expected": "This one"}))
    db.commit()
    return slide_id, plan.id
