"""Course translation jobs limited to quizzes, and what a job's estimate says.

Pins: a course job can be limited to its quizzes (scope QUIZ), which reads only
the quiz texts — no slide titles, no HTML document slides, no question/assignment
slides — so a course full of HTML pages is not translated and billed when only its
quizzes need a translation; FULL reads exactly what it read before. The estimate
of a course job is what the job charges: per text at the per-item rate, nothing
for texts translation memory already holds, and the course base only as the
balance needed to start. The DB and the rate card are stubs.
"""
from __future__ import annotations

from types import SimpleNamespace
from typing import Any, Dict, List

import pytest

ts = pytest.importorskip("app.services.translation_service")


class _FakeDb:
    """Answers each extraction query by what it reads; remembers the queries run."""

    def __init__(self) -> None:
        self.queries: List[str] = []

    def execute(self, clause: Any, params: Dict[str, Any]) -> Any:
        sql = str(clause)
        self.queries.append(sql)
        if "document_slide" in sql:
            rows = [SimpleNamespace(slide_id="s-html", title="Leçon 1", description=None,
                                    doc_type="HTML", published_data="<p>page</p>")]
        elif "JOIN quiz_slide qs ON" in sql and "quiz_slide_question_options" in sql:
            rows = [SimpleNamespace(rich_text_id="rt-opt", content="<p>suis</p>")]
        elif "JOIN quiz_slide qs ON" in sql and "quiz_slide_question" in sql:
            rows = [SimpleNamespace(rich_text_id="rt-q", content="<p>Je ___ allé.</p>")]
        elif "JOIN quiz_slide qs ON" in sql:
            rows = [SimpleNamespace(rich_text_id="rt-desc", content="<p>Quiz du jour</p>")]
        elif "assignment_slide" in sql:
            rows = [SimpleNamespace(rich_text_id="rt-asg", content="<p>Écrivez</p>")]
        else:  # question slides
            rows = [SimpleNamespace(rich_text_id="rt-qs", content="<p>Question</p>")]
        return SimpleNamespace(fetchall=lambda: rows)


def test_course_scope_is_full_or_quiz():
    assert ts.normalize_course_scope(None) == "FULL"
    assert ts.normalize_course_scope(" quiz ") == "QUIZ"
    assert ts.normalize_course_scope("FULL") == "FULL"
    with pytest.raises(ValueError):
        ts.normalize_course_scope("STRINGS")


def test_three_quiz_queries_are_picked_out():
    assert len(ts._QUIZ_RICH_TEXT_SQLS) == 3
    assert all(sql in ts._RICH_TEXT_SQLS for sql in ts._QUIZ_RICH_TEXT_SQLS)


def test_quiz_scope_reads_only_the_quiz_texts():
    db = _FakeDb()
    items = ts.extract_items(db, "ps-1", "QUIZ")

    assert sorted(item["item_id"] for item in items) == ["RT:rt-desc", "RT:rt-opt", "RT:rt-q"]
    assert all(item["target_type"] == "RICH_TEXT" for item in items)
    assert not any("document_slide" in sql or "assignment_slide" in sql for sql in db.queries)
    assert all(item["source_hash"] == ts.sha256_text(item["text"]) for item in items)


def test_full_scope_is_unchanged():
    db = _FakeDb()
    items = ts.extract_items(db, "ps-1")

    ids = {item["item_id"] for item in items}
    assert "EF:SLIDE:s-html:title" in ids
    assert "EF:DOCUMENT_SLIDE:s-html:published_data" in ids
    assert {"RT:rt-q", "RT:rt-opt", "RT:rt-desc", "RT:rt-asg", "RT:rt-qs"} <= ids
    assert len(db.queries) == 1 + len(ts._RICH_TEXT_SQLS)


class _Estimator:
    def __init__(self, db):
        pass

    def estimate(self, tool, params):
        assert tool == "translate_course"
        return {"estimated_credits": 25.0, "breakdown": [{"component": tool}]}

    def get_tool_pricing(self, tool_key=None, institute_id=None):
        return {"translate_rich_text": {"per_unit_credits": "0.02", "flat_base_credits": "0",
                                        "params": {"chars_per_unit": "100"}}}


class _TmDb:
    """Translation memory already holds the text with hash h-old for this language pair."""

    def __init__(self):
        self.params = None

    def execute(self, clause, params):
        self.params = params
        rows = [("h-old",)] if "translation_memory" in str(clause) else []
        return SimpleNamespace(fetchall=lambda: rows)


ITEMS = [
    {"item_id": "RT:a", "source_hash": "h-new1", "chars": 150},  # 2 units
    {"item_id": "RT:b", "source_hash": "h-new2", "chars": 50},   # 1 unit
    {"item_id": "RT:c", "source_hash": "h-old", "chars": 300},   # memory hit: free
]


def _estimate(monkeypatch, db, institute_id=None, scope="quiz"):
    seen: Dict[str, Any] = {}

    def fake_extract(db_, package_session_id, scope="FULL"):
        seen["scope"] = scope
        return [dict(item) for item in ITEMS]

    monkeypatch.setattr(ts, "extract_items", fake_extract)
    monkeypatch.setattr("app.services.tool_cost_estimator.ToolCostEstimator", _Estimator)
    result = ts.estimate_translation(
        db, scope=scope, package_session_id="ps-1", item_counts=None, institute_id=institute_id,
        target_locale="de", source_locale="fr")
    return result, seen


def test_estimate_is_what_the_job_charges(monkeypatch):
    db = _TmDb()
    result, seen = _estimate(monkeypatch, db)

    assert seen["scope"] == "QUIZ"
    assert result["scope"] == "QUIZ"
    # 0.04 + 0.02; the memory hit is free and the course base is not charged.
    assert result["estimated_credits"] == pytest.approx(0.06)
    assert result["items_found"] == 3
    assert result["items_to_translate"] == 2
    assert result["items_free"] == 1
    assert result["minimum_balance"] == 25.0
    assert db.params["s"] == "fr" and db.params["t"] == "de"


def test_full_scope_is_estimated_the_same_way(monkeypatch):
    result, seen = _estimate(monkeypatch, _TmDb(), scope="FULL")
    assert seen["scope"] == "FULL"
    assert result["estimated_credits"] == pytest.approx(0.06)


def test_enough_credits_means_the_start_balance_too(monkeypatch):
    from app.services import credit_service

    balance = {"value": 10}
    monkeypatch.setattr(credit_service.CreditService, "__init__", lambda self, db: None)
    monkeypatch.setattr(credit_service.CreditService, "get_balance",
                        lambda self, inst: SimpleNamespace(current_balance=ts.Decimal(balance["value"])))

    low, _ = _estimate(monkeypatch, _TmDb(), institute_id="inst")
    assert low["sufficient"] is False  # 10 covers 0.06 but not the 25 a job needs to start
    balance["value"] = 30
    ok, _ = _estimate(monkeypatch, _TmDb(), institute_id="inst")
    assert ok["sufficient"] is True
    assert ok["balance_after"] == pytest.approx(29.94)


def test_charge_and_estimate_share_one_formula():
    rate = (ts.Decimal("0"), ts.Decimal("0.02"), ts.Decimal("100"))
    assert ts.parametric_item_credits(rate, 150) == ts.Decimal("0.04")
    assert ts.parametric_item_credits(rate, 100) == ts.Decimal("0.02")
    assert ts.parametric_item_credits(rate, 0) == ts.Decimal("0")
