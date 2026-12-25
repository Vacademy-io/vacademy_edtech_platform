"""Course translation jobs limited to quizzes.

Pins: a course job can be limited to its quizzes (scope QUIZ), which reads only
the quiz texts — no slide titles, no HTML document slides, no question/assignment
slides — so a course full of HTML pages is not translated and billed when only its
quizzes need a translation; FULL reads exactly what it read before. The DB is a stub.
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
