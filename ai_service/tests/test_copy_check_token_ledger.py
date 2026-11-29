"""Per-step token ledger for a copy check (token_ledger.py + grader stages)."""

import asyncio
import json
import types

from app.services.copy_check import grader as grader_mod
from app.services.copy_check import token_ledger
from app.services.copy_check.grader import CopyCheckGrader, usage_breakdown


def _usage(prompt, completion, cached=0, reasoning=0):
    return {
        "prompt_tokens": prompt,
        "completion_tokens": completion,
        "prompt_tokens_details": {"cached_tokens": cached},
        "completion_tokens_details": {"reasoning_tokens": reasoning},
    }


def test_usage_breakdown_reads_cached_and_reasoning_tokens():
    assert usage_breakdown(_usage(1000, 200, cached=640, reasoning=50)) == {
        "prompt": 1000, "cached": 640, "completion": 200, "reasoning": 50,
    }
    # No split reported: the whole total is input, as billing has always counted it.
    assert usage_breakdown({"total_tokens": 77}) == {"prompt": 77, "cached": 0, "completion": 0, "reasoning": 0}
    assert usage_breakdown(None) == {"prompt": 0, "cached": 0, "completion": 0, "reasoning": 0}


def test_each_step_is_counted_under_its_own_name_and_billing_totals_are_unchanged():
    g = CopyCheckGrader(llm=None)
    g.sink("vision").add_usage(_usage(5000, 900))
    g.sink("vision").add_usage(_usage(4000, 800, cached=1000))
    g.sink("locate").add_usage(_usage(3000, 100))
    g.add_usage(_usage(2000, 300))           # a grading call
    g.sink("rubric").add_tokens(500)         # criteria generation (unsplit)

    ledger = g.stage_ledger()
    assert ledger["vision"] == {"calls": 2, "prompt": 9000, "cached": 1000, "completion": 1700, "reasoning": 0}
    assert ledger["locate"]["calls"] == 1
    assert ledger["grade"]["prompt"] == 2000
    assert ledger["rubric"] == {"calls": 1, "prompt": 500, "cached": 0, "completion": 0, "reasoning": 0}
    # Billing still reads the same totals as before the ledger existed.
    assert g.prompt_tokens == 5000 + 4000 + 3000 + 2000 + 500
    assert g.completion_tokens == 900 + 800 + 100 + 300
    assert g.tokens_used == g.prompt_tokens + g.completion_tokens


def test_an_escalation_is_labelled_without_relabelling_other_questions():
    class _LLM:
        def __init__(self):
            self.calls = 0

        async def chat_completion(self, **kwargs):
            self.calls += 1
            # First call per question: low confidence -> escalation.
            conf = 0.2 if self.calls % 2 == 1 else 0.9
            return {
                "content": json.dumps({"marks_awarded": 1, "confidence": conf, "criteria_breakdown": []}),
                "usage": _usage(100, 10),
            }

    g = CopyCheckGrader(llm=_LLM())
    q = {"question_id": "q1", "question_text": "?", "question_type": "LONG_ANSWER", "max_marks": 2}
    asyncio.run(g.grade_question(q, {"max_marks": 2, "criteria": []}, {"pages": []}))
    ledger = g.stage_ledger()
    assert ledger["grade"]["calls"] == 1
    assert ledger["grade_escalation"]["calls"] == 1
    # The label is reset after the escalation.
    assert grader_mod._GRADE_STAGE.get() == "grade"


def test_build_totals_the_steps_and_works_without_a_ledger():
    g = CopyCheckGrader(llm=None)
    g.sink("vision").add_usage(_usage(100, 10, cached=40))
    g.add_usage(_usage(50, 5))
    out = token_ledger.build(g, lane="COPY", outcome="billed", pages=3, questions=4, model="m")
    assert out["totals"] == {"calls": 2, "prompt": 150, "cached": 40, "completion": 15, "reasoning": 0}
    assert out["pages"] == 3 and out["lane"] == "COPY" and out["v"] == token_ledger.LEDGER_VERSION

    fake = types.SimpleNamespace()
    assert token_ledger.sink(fake, "vision") is fake
    assert token_ledger.build(fake, lane="COPY", outcome="failed")["totals"]["calls"] == 0


def test_record_saves_only_when_billed_and_never_raises(monkeypatch):
    executed = []

    class _DB:
        def execute(self, stmt, params):
            executed.append((str(stmt), params))

    class _Ctx:
        def __enter__(self):
            return _DB()

        def __exit__(self, *a):
            return False

    import app.db as db_mod
    monkeypatch.setattr(db_mod, "db_session", lambda: _Ctx())

    ledger = {"v": 1, "totals": {}}
    token_ledger.record("job-1", ledger, save=False)
    assert executed == []
    token_ledger.record("job-1", ledger, save=True)
    assert len(executed) == 1
    sql, params = executed[0]
    assert "metadata IS NULL" in sql and "request_type = 'evaluation'" in sql
    assert params["request_id"] == "job-1"
    assert json.loads(params["meta"]) == {"copy_check_ledger": ledger}

    def _boom():
        raise RuntimeError("db down")

    monkeypatch.setattr(db_mod, "db_session", _boom)
    token_ledger.record("job-2", ledger, save=True)  # must not raise
