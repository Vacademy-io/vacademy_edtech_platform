"""find_batch: when the whole phrase matches nothing, every word must appear in the batch name."""
import json
import types

import pytest

from app.services import assistant_tool_registry as registry

INST = "inst-1"


class _Db:
    def __init__(self, results):
        self.results, self.statements = list(results), []

    def execute(self, stmt, params=None):
        self.statements.append((str(stmt), params))
        rows = self.results.pop(0) if self.results else []
        return types.SimpleNamespace(fetchall=lambda: rows)


def _ctx(db):
    return types.SimpleNamespace(db=db, principal=types.SimpleNamespace(institute_id=INST))


def test_filler_words_are_dropped_and_order_kept():
    assert registry._find_batch_words("the JEE Class 11 Kota batch") == ["jee", "class", "11", "kota"]


@pytest.mark.asyncio
async def test_words_in_any_order_find_the_batch():
    row = ("ps-kota", "Kota (Head Office) JEE Main + Advanced - Class 11 (2026-27)", "ACTIVE", 4)
    db = _Db([[], [row]])
    out = json.loads(await registry._execute_find_batch({"query": "JEE Class 11 Kota"}, _ctx(db)))
    assert [m["package_session_id"] for m in out["matches"]] == ["ps-kota"]
    sql, params = db.statements[1]
    assert sql.count(" LIKE :w") == 4 and "pi.institute_id = :inst" in sql
    assert params == {"inst": INST, "w0": "%jee%", "w1": "%class%", "w2": "%11%", "w3": "%kota%"}


@pytest.mark.asyncio
async def test_a_whole_phrase_match_skips_the_word_search():
    db = _Db([[("ps-1", "Class 10 (2026)", "ACTIVE", 12)]])
    out = json.loads(await registry._execute_find_batch({"query": "class 10"}, _ctx(db)))
    assert out["matches"][0]["package_session_id"] == "ps-1" and len(db.statements) == 1


def test_live_class_scheduling_brings_find_batch():
    assert "live_class_edits" in registry.ASSISTANT_TOOLS["find_batch"].setting_keys_any


def test_the_prompt_tells_the_model_today():
    from app.services.assistant_service import _today_line

    assert "Today is" in _today_line() and "2" in _today_line()


def _routes_dir():
    from pathlib import Path

    return Path(__file__).resolve().parents[2] / "frontend-admin-dashboard" / "src" / "routes"


def test_open_page_knows_every_route():
    from app.services.assistant_actions.tools import _PAGE_ROOTS

    d = _routes_dir()
    if not d.is_dir():
        pytest.skip("admin dashboard not checked out")
    real = {p.name.split(".")[0] for p in d.iterdir() if not p.name.startswith(("-", "__"))}
    assert _PAGE_ROOTS <= real, sorted(_PAGE_ROOTS - real)
    assert "study-library" in _PAGE_ROOTS and "audience-manager" in _PAGE_ROOTS


@pytest.mark.asyncio
async def test_open_page_refuses_a_made_up_page():
    from app.services.assistant_actions.tools import _open_page

    ctx = types.SimpleNamespace(ui_events=[])
    out = json.loads(await _open_page({"route": "/live-classes"}, ctx))
    assert out["error"] == "unknown_page" and ctx.ui_events == []
    out = json.loads(await _open_page({"route": "/study-library/live-session"}, ctx))
    assert out["opened"] == "/study-library/live-session" and ctx.ui_events[0]["to"] == "/study-library/live-session"
