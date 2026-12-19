"""The assistant never ends a turn blank, and find_in_code answers how-to questions from the code."""
from __future__ import annotations

import json
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent))

from test_assistant_suggestions import _Turn  # noqa: E402

from app.services import assistant_service as asv  # noqa: E402
from app.services.assistant_actions import code_answer  # noqa: E402
from app.services.assistant_tool_registry import ASSISTANT_TOOLS  # noqa: E402

pytestmark = pytest.mark.anyio


@pytest.fixture
def anyio_backend():
    return "asyncio"


async def test_a_model_that_keeps_calling_tools_still_answers(monkeypatch):
    # EduStream: eight course lookups in a row, then nothing. Now the last step has no tools and must answer.
    script = [("courses", {"action": "list"})] * 7 + ["Modules 5-7 are empty in 3 courses: A, B and C."]
    turn = _Turn(monkeypatch, script=script)
    events = await turn.ask("which of the courses have missing content")
    assert _Turn.final(events)["content"].startswith("Modules 5-7")
    assert sum(1 for m in turn.store if m.message_type == "tool_call") == 7


async def test_a_tool_call_on_the_last_step_is_dropped_and_the_admin_still_gets_words(monkeypatch):
    turn = _Turn(monkeypatch, script=[("courses", {"action": "list"})] * 12)
    events = await turn.ask("which of the courses have missing content")
    assert sum(1 for m in turn.store if m.message_type == "tool_call") == asv._MAX_ITERATIONS - 1
    assert _Turn.final(events)["content"] == asv.EMPTY_ANSWER


async def test_the_last_step_tells_the_model_to_answer(monkeypatch):
    seen = []
    turn = _Turn(monkeypatch, script=[("courses", {})] * 7 + ["ok"])
    real = asv.ChatLLMClient

    class Spy(real):
        async def chat_completion_stream(self, messages, tools=None, **kw):
            seen.append((tools, messages[-1]))
            async for c in super().chat_completion_stream(messages, tools=tools, **kw):
                yield c

    monkeypatch.setattr(asv, "ChatLLMClient", Spy)
    await turn.ask("which courses")
    assert seen[-1][0] is None and "out of steps" in seen[-1][1]["content"]
    assert all(t is not None for t, _ in seen[:-1])


async def test_the_prompt_sends_unmatched_how_tos_to_the_code(monkeypatch):
    turn = _Turn(monkeypatch, script=["Here you go."])
    await turn.ask("how to add payment plan to a course")
    prompt = turn.prompts[0]
    assert "find_in_code" in prompt and "it isn't documented" not in prompt.replace("Never answer 'it isn't documented'", "")


def test_find_in_code_is_on_wherever_help_is_and_never_over_mcp():
    spec = ASSISTANT_TOOLS["find_in_code"]
    assert spec.setting_key == "search_help_knowledge" and spec.default_enabled and spec.mode == "READ"
    from app.mcp import constants

    assert "find_in_code" not in json.dumps({k: v for k, v in vars(constants).items() if k.isupper()}, default=str)


async def test_find_in_code_gives_steps_and_drops_a_made_up_page(monkeypatch, tmp_path):
    from app.services.institute_agent import code_store, loop

    calls = []

    def fake_run(system, prompt, schema, tools, tool_defs, **kw):
        calls.append(prompt)
        return {"result": {"found": "yes", "answer": "1. Open Courses\n2. Click Payment plan", "page": "/made-up",
                           "evidence": ["x.tsx"]}, "error": None, "cost_usd": 0.001, "seconds": 9, "turns": 4}

    monkeypatch.setattr(code_store, "ensure_code", lambda: tmp_path)
    monkeypatch.setattr(loop, "run", fake_run)
    monkeypatch.setattr(code_answer, "_real_route", lambda p: p == "/study-library/courses")
    code_answer._cache.clear()
    out = json.loads(await code_answer.find_in_code({"question": "How to add a payment plan to a course?"}, None))
    assert out["found"] == "yes" and out["answer"].startswith("1. Open Courses") and out["page"] is None
    assert "do not mention code" in out["how_to_use"] and "evidence" not in out
    again = json.loads(await code_answer.find_in_code({"question": "how to add a payment plan to a course"}, None))
    assert again.get("cached") is True and len(calls) == 1


async def test_find_in_code_without_an_answer_says_so(monkeypatch, tmp_path):
    from app.services.institute_agent import code_store, loop

    monkeypatch.setattr(code_store, "ensure_code", lambda: tmp_path)
    monkeypatch.setattr(loop, "run", lambda *a, **k: {"result": None, "error": "the model did not give a result"})
    code_answer._cache.clear()
    out = json.loads(await code_answer.find_in_code({"question": "how do bundles work"}, None))
    assert out["error"] == "no_answer"


def test_names_not_on_any_admin_screen_are_caught():
    from pathlib import Path

    repo = Path(__file__).resolve().parents[2]
    answer = ('Open the "Starting layout" dropdown, pick "Video focus", and turn off "Only host can share webcam" '
              'and "Restrict webcams to host".')
    assert code_answer.missing_names(repo, answer) == ["Video focus", "Restrict webcams to host"]


def test_the_code_copy_keeps_the_english_screen_text_but_not_other_public_files():
    from app.services.institute_agent.code_store import _wanted

    assert _wanted("repo/frontend-admin-dashboard/public/locales/en/settings.json", 5000)
    assert not _wanted("repo/frontend-admin-dashboard/public/locales/hi/settings.json", 5000)
    assert not _wanted("repo/frontend-admin-dashboard/public/animations/a.json", 5000)


def test_the_admins_own_words_quoted_back_are_not_flagged():
    from pathlib import Path

    repo = Path(__file__).resolve().parents[2]
    q = "in recordings only host video is showing"
    assert code_answer.missing_names(repo, 'About "only host video is showing": use "Starting layout".', q) == []
