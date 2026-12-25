"""What a group AI class is charged, through the REAL shared charging code
(tool price -> usage row -> credit ledger) on a REAL Postgres.

The point of these tests: a teaching minute counts as charged only when it is
in the credit ledger. The shared code records the usage first and swallows a
deduction that fails, so "it did not raise" proves nothing.

The ledger tables are stand-ins with the columns the charging code writes
(as in tests/test_plans_money_pg.py); ai_tool_pricing, institute_tool_pricing
and the class tables are the real definitions. Usage events (the V586
metering tables) are not there, so they are off, as on a server where that
migration has not run.

Skipped unless AI_LIMITS_PG_URL points at a throwaway Postgres 16 server:

  AI_LIMITS_PG_URL=postgresql+psycopg://postgres@127.0.0.1:5432/postgres \
    python -m pytest tests/test_tutor_group_billing.py -q
"""
import threading
import uuid
from datetime import timedelta
from decimal import Decimal

import pytest
from sqlalchemy import text

from app.models.ai_token_usage import AiTokenUsage
from app.services import credit_service
from app.services.spatius_service import SPATIUS_USD_PER_MINUTE
from app.services.tutor.group import billing, runner, store
from app.services.tutor.runtime.settings import TutorSettings
from tutor_group_pg_helpers import create_table_sql, make_lesson, make_session, new_id, scope, scratch_database

LEDGER = """
CREATE TABLE institute_credits (id VARCHAR(64) PRIMARY KEY, institute_id VARCHAR(64) UNIQUE,
  total_credits NUMERIC(12,2), used_credits NUMERIC(12,2), current_balance NUMERIC(12,2),
  low_balance_threshold NUMERIC(12,2), created_at TIMESTAMP, updated_at TIMESTAMP);
CREATE TABLE credit_transactions (id UUID PRIMARY KEY, institute_id VARCHAR(64),
  transaction_type VARCHAR(32), amount NUMERIC(12,4), balance_after NUMERIC(12,2), description TEXT,
  reference_id VARCHAR(64),
  request_type VARCHAR(64), model_name VARCHAR(128), batch_id VARCHAR(255), external_reference_id VARCHAR(255),
  user_id VARCHAR(255), user_role VARCHAR(64), subject_user_id VARCHAR(255), granted_by VARCHAR(255),
  created_at TIMESTAMP);
-- V243: what makes a charge with the same key impossible to write twice
CREATE UNIQUE INDEX ux_ct_ext ON credit_transactions(external_reference_id) WHERE external_reference_id IS NOT NULL;
CREATE TABLE credit_alerts (id VARCHAR(64) PRIMARY KEY, institute_id VARCHAR(64), alert_type VARCHAR(32),
  threshold_value NUMERIC, current_balance NUMERIC, acknowledged BOOLEAN DEFAULT FALSE, created_at TIMESTAMP);
"""


@pytest.fixture(scope="module")
def Session():
    factory = scratch_database()
    try:
        with factory.engine.begin() as c:
            c.exec_driver_sql(LEDGER)
            c.exec_driver_sql(create_table_sql("V545", "institute_tool_pricing"))
        AiTokenUsage.__table__.create(factory.engine)
        with factory.engine.begin() as c:              # added to the real table by a later migration
            c.exec_driver_sql("ALTER TABLE ai_token_usage ADD COLUMN IF NOT EXISTS credits_used NUMERIC")
    except BaseException:
        factory.close()
        raise
    yield factory
    factory.close()


@pytest.fixture(autouse=True)
def _wired(Session, monkeypatch):
    scratch = scope(Session)
    for module in (billing, store, runner):
        monkeypatch.setattr(module, "db_session", scratch)
    # Low-balance alerts send notifications; they are not what is under test.
    monkeypatch.setattr(credit_service.CreditService, "_check_and_create_alerts", lambda self, *a, **k: None)
    return scratch


@pytest.fixture
def db(_wired):
    with _wired() as s:
        yield s


def wallet(db, balance):
    """An institute with this many credits. Returns its id (a UUID, as every real institute's is)."""
    institute = str(uuid.uuid4())
    db.execute(text("""INSERT INTO institute_credits (id, institute_id, total_credits, used_credits, current_balance,
                                                      low_balance_threshold, created_at, updated_at)
                       VALUES (:id, :i, :b, 0, :b, 0, now(), now())"""), {"id": new_id("w"), "i": institute, "b": balance})
    db.commit()
    return institute


def balance(db, institute):
    db.rollback()
    return db.execute(text("SELECT current_balance FROM institute_credits WHERE institute_id = :i"),
                      {"i": institute}).scalar()


def ledger(db, institute):
    db.rollback()
    return db.execute(text("""SELECT transaction_type, amount, balance_after, description, request_type, model_name,
                                     external_reference_id
                              FROM credit_transactions WHERE institute_id = :i ORDER BY created_at, external_reference_id"""),
                      {"i": institute}).fetchall()


def usage_rows(db, class_id):
    """Usage rows of a class (each carries the class id as its request id), oldest first: what the vendor cost us."""
    db.rollback()
    return [r[0] for r in db.execute(text("SELECT total_price FROM ai_token_usage WHERE request_id = :c ORDER BY created_at"),
                                     {"c": class_id}).fetchall()]


# ── one minute ───────────────────────────────────────────────────────────────

def test_a_class_minute_costs_ten_credits_and_is_in_the_ledger_once_however_often_it_is_tried(db):
    inst, cid = wallet(db, 100), new_id("class")
    assert billing.minute_charged(class_id=cid, minute_no=1) is False
    assert billing.charge_minute(class_id=cid, institute_id=inst, minute_no=1, face=True) is True
    rows = ledger(db, inst)
    assert len(rows) == 1
    kind, amount, after, description, request_type, model, key = rows[0]
    assert (kind, amount, after, request_type, model) == ("USAGE_DEDUCTION", Decimal("-10"), Decimal("90"),
                                                         "conversation", "tutor-class")
    assert key == billing.minute_key(cid, 1) == f"tutor_class:{cid}:1" and "AI class" in description
    assert balance(db, inst) == Decimal("90")
    # what the face cost us for the minute is on the usage row; the institute is charged the flat rate only
    usage = usage_rows(db, cid)
    assert len(usage) == 1 and float(usage[0]) == pytest.approx(SPATIUS_USD_PER_MINUTE)

    # tried again (the server asked twice, or another server carried the class on): nothing more is written
    for _ in range(3):
        assert billing.charge_minute(class_id=cid, institute_id=inst, minute_no=1, face=True) is True
    assert len(ledger(db, inst)) == 1 and balance(db, inst) == Decimal("90") and len(usage_rows(db, cid)) == 1
    assert billing.minute_charged(class_id=cid, minute_no=1) is True

    # the next minute, and the same minute of another class, are charges of their own
    other = new_id("class")
    assert billing.charge_minute(class_id=cid, institute_id=inst, minute_no=2) is True
    assert billing.charge_minute(class_id=other, institute_id=inst, minute_no=1) is True
    assert balance(db, inst) == Decimal("70")
    assert sorted(r[6] for r in ledger(db, inst)) == sorted([f"tutor_class:{cid}:1", f"tutor_class:{cid}:2",
                                                             f"tutor_class:{other}:1"])
    # without the face nothing is put down as vendor cost for the minute
    assert len(usage_rows(db, cid)) == 2 and not usage_rows(db, cid)[1] and not any(usage_rows(db, other))


def test_the_same_minute_tried_by_many_at_once_is_charged_once(db):
    inst, cid = wallet(db, 500), new_id("class")
    gate, results = threading.Barrier(8), []

    def charge():
        gate.wait(timeout=10)
        results.append(billing.charge_minute(class_id=cid, institute_id=inst, minute_no=7))
    threads = [threading.Thread(target=charge) for _ in range(8)]
    for t in threads:
        t.start()
    for t in threads:
        t.join(timeout=30)
    assert results == [True] * 8                                     # each one either charged it or found it charged
    assert len(ledger(db, inst)) == 1 and balance(db, inst) == Decimal("490")


def test_a_minute_that_was_taught_is_charged_even_when_the_balance_has_run_out(db):
    inst, cid = wallet(db, 4), new_id("class")
    assert billing.charge_minute(class_id=cid, institute_id=inst, minute_no=1) is True
    assert balance(db, inst) == Decimal("-6") and len(ledger(db, inst)) == 1


def test_a_charge_that_does_not_reach_the_ledger_is_reported_as_owed_and_goes_through_later(db, monkeypatch):
    inst, cid = wallet(db, 100), new_id("class")
    real = credit_service.CreditService.deduct_credits

    def broken(self, request):
        raise RuntimeError("the ledger cannot be written")
    monkeypatch.setattr(credit_service.CreditService, "deduct_credits", broken)
    # the shared code swallows the failure: only the look at the ledger tells
    assert billing.charge_minute(class_id=cid, institute_id=inst, minute_no=1) is False
    assert ledger(db, inst) == [] and balance(db, inst) == Decimal("100")
    assert billing.minute_charged(class_id=cid, minute_no=1) is False

    monkeypatch.setattr(credit_service.CreditService, "deduct_credits", real)
    assert billing.charge_minute(class_id=cid, institute_id=inst, minute_no=1) is True
    assert len(ledger(db, inst)) == 1 and balance(db, inst) == Decimal("90")

    # a database that cannot even be asked: owed, never "charged"
    def down():
        raise RuntimeError("no database")
    monkeypatch.setattr(billing, "db_session", down)
    assert billing.minute_charged(class_id=cid, minute_no=2) is None
    assert billing.charge_minute(class_id=cid, institute_id=inst, minute_no=2) is False


def test_a_class_without_an_institute_has_nobody_to_charge(db):
    cid = new_id("class")
    assert billing.charge_minute(class_id=cid, institute_id="", minute_no=1) is True      # trying again would change nothing
    db.rollback()
    assert db.execute(text("SELECT count(*) FROM credit_transactions WHERE external_reference_id = :k"),
                      {"k": billing.minute_key(cid, 1)}).scalar() == 0


# ── before a class ───────────────────────────────────────────────────────────

def test_a_class_is_checked_against_its_length_at_least_ten_minutes_and_at_most_the_longest_a_class_may_run(db):
    assert billing.PREFLIGHT_MAX_MINUTES == runner.MAX_CLASS_MINUTES
    inst = wallet(db, 700)
    got = billing.preflight(db, inst, 60)
    assert (got["ok"], got["minutes"], float(got["credits"]), float(got["balance"])) == (True, 60, 600.0, 700.0)
    got = billing.preflight(db, inst, 90)
    assert (got["ok"], float(got["credits"])) == (False, 900.0)
    assert billing.preflight(db, inst, 2)["minutes"] == 10 and float(billing.preflight(db, inst, 2)["credits"]) == 100.0
    got = billing.preflight(db, inst, 100_000)
    assert (got["ok"], got["minutes"], float(got["credits"])) == (False, 180, 1800.0)
    assert float(billing.credits_per_minute(db)) == 10.0
    assert balance(db, inst) == Decimal("700")                       # asking costs nothing


# ── minutes still owed when a class is over ──────────────────────────────────

@pytest.fixture
def _course(monkeypatch):
    monkeypatch.setattr(runner, "resolve_settings", lambda db, package_id, institute_id: TutorSettings(
        teacher_name="Asha", tts_provider="sarvam", voice_pace=1.0, languages=["en"]))


def test_minutes_taught_and_not_charged_when_a_class_ended_are_charged_afterwards(db, _course, monkeypatch):
    INSTITUTE = wallet(db, 5000)

    def new_class():
        ls, ss = make_session(db, starts_in=timedelta(minutes=-1), institute=INSTITUTE)
        store.save_setup(db, live_session_id=ls, institute_id=INSTITUTE,
                         slide_ids=[make_lesson(db, institute=INSTITUTE)[0]],
                         package_session_id=None, language=None, options={}, user_id="staff")
        db.commit()
        row = runner.class_for_entry(db, store.schedule_facts(db, ss))
        db.commit()
        return row["id"]

    def ended_class(*, taught, charged, days_ago=0):
        cid = new_class()
        assert store.claim(cid, "pod-a", 45)
        for minute in range(1, charged + 1):
            assert billing.charge_minute(class_id=cid, institute_id=INSTITUTE, minute_no=minute)
        store.set_minutes(cid, charged, taught)
        store.save_final(cid, "pod-a", {"reason": "completed", "learners": []})
        if days_ago:
            db.execute(text("UPDATE tutor_class SET ended_at = ended_at - make_interval(days => :d) WHERE id = :c"),
                       {"d": days_ago, "c": cid})
            db.commit()
        return cid

    paid = ended_class(taught=120, charged=2)                        # two whole minutes, both charged
    short = ended_class(taught=150, charged=1)                       # three started minutes, one charged
    none = ended_class(taught=61, charged=0)                         # the ledger was away for the whole class
    old = ended_class(taught=600, charged=0, days_ago=5)             # too long ago: left for a person to look at
    live = new_class()
    store.set_minutes(live, 0, 300)                                  # still being given: its own server charges it

    assert {r["id"] for r in store.owed(50)} == {short, none}
    before = balance(db, INSTITUTE)
    assert runner.settle_owed(50) == 4                               # 2 for `short`, 2 for `none`
    assert balance(db, INSTITUTE) == before - Decimal("40")
    db.rollback()
    assert store.class_by_id(db, short)["minutes_charged"] == 3 and store.class_by_id(db, none)["minutes_charged"] == 2
    assert store.class_by_id(db, paid)["minutes_charged"] == 2 and store.class_by_id(db, old)["minutes_charged"] == 0
    assert store.owed(50) == [] and runner.settle_owed(50) == 0      # settled: nothing is charged twice
    assert balance(db, INSTITUTE) == before - Decimal("40")

    # a ledger that is still away leaves them owed, to be tried again at the next look
    later = ended_class(taught=200, charged=1)
    real = credit_service.CreditService.deduct_credits
    monkeypatch.setattr(credit_service.CreditService, "deduct_credits",
                        lambda self, request: (_ for _ in ()).throw(RuntimeError("away")))
    assert runner.settle_owed(50) == 0 and [r["id"] for r in store.owed(50)] == [later]
    monkeypatch.setattr(credit_service.CreditService, "deduct_credits", real)
    assert runner.settle_owed(50) == 3
    db.rollback()
    assert store.class_by_id(db, later)["minutes_charged"] == 4 and store.owed(50) == []

