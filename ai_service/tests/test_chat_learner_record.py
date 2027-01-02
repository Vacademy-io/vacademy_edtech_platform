"""The learner chat and its voice calls use the learner's own record (name, courses, classes,
tests, results, progress, points, a question to their teacher) only for a caller whose token
names the session's learner in the session's institute. Everybody else gets the chat without
it (app/core/chat_auth.learner_record_open)."""
from __future__ import annotations

import asyncio
import json
import logging
import sys
from pathlib import Path
from types import SimpleNamespace

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app import config  # noqa: E402
from app.config import Settings, chat_record_mode  # noqa: E402
from app.core import chat_auth  # noqa: E402
from app.core.chat_auth import ChatCaller, learner_record_open  # noqa: E402
from app.routers import voice_agent  # noqa: E402
from app.schemas.chat_agent import MessageIntent, QuizData, QuizFeedback  # noqa: E402
from app.services import ai_chat_agent_service as mod  # noqa: E402
from app.services import learner_tools  # noqa: E402
from app.services import voice_session_service as vss  # noqa: E402
from app.services.context_resolver_service import ContextResolverService  # noqa: E402
from app.services.tool_manager_service import (  # noqa: E402
    RECORD_CLOSED_RESULT, RECORD_FREE_TOOL_DEFINITIONS, RECORD_FREE_TOOLS, TOOL_DEFINITIONS, ToolManagerService,
)
from test_course_knowledge_chat import (  # noqa: E402,F401
    INST, SESSION, USER, Course, RecordingService, ScriptedLLM, World, _client, _run, _tool_call, _tool_names, patched,
)
from test_course_knowledge_voice import make_service, socket_env, tool_call  # noqa: E402,F401

CONFIRMED = {"caller_verified": True}
#: What a message carries when its sender was not confirmed, or says so itself.
NOT_CONFIRMED = [{}, {"caller_verified": False}, {"caller_verified": "true"}, {"caller_verified": 1}]


@pytest.fixture
def log_mode(monkeypatch):
    monkeypatch.setattr(chat_auth, "get_settings", lambda: SimpleNamespace(ai_chat_record_mode="log"))


@pytest.fixture
def resolver_calls(monkeypatch):
    """Replaces the context loader of a chat turn (after `patched`); returns what it was asked."""
    calls = []

    class Resolver:
        def __init__(self, db):
            pass

        async def resolve_context(self, *a, record_open=False, **kw):
            calls.append(record_open)
            return {"context_type": "general", "context_data": {},
                    "user_details": {"name": "Asha Rao" if record_open else None}}

    return calls, lambda: monkeypatch.setattr(mod, "ContextResolverService", Resolver)


# ── the rule and its switch ──────────────────────────────────────────────────

def test_only_a_confirmed_caller_opens_the_record(caplog):
    with caplog.at_level(logging.INFO, logger=chat_auth.logger.name):
        assert learner_record_open(True, "chat") is True
        assert caplog.text == ""
        for value in (False, None, "true", 1):
            assert learner_record_open(value, "chat") is False
    lines = [r.getMessage() for r in caplog.records]
    assert lines == ["AI_CHAT_RECORD_NOT_CONFIRMED surface=chat mode=enforce"] * 4


def test_log_mode_serves_and_writes_it_down(log_mode, caplog):
    with caplog.at_level(logging.INFO, logger=chat_auth.logger.name):
        assert learner_record_open(False, "voice") is True
    assert [r.getMessage() for r in caplog.records] == ["AI_CHAT_RECORD_NOT_CONFIRMED surface=voice mode=log"]


@pytest.mark.parametrize("value, mode, known", [
    (None, "enforce", True), ("", "enforce", True), ("enforce", "enforce", True),
    (" Log ", "log", True), ("off", "enforce", False), ("logs", "enforce", False),
])
def test_only_log_logs_and_startup_says_which(monkeypatch, caplog, value, mode, known):
    monkeypatch.setenv("JWT_SECRET_KEY", "a-key-for-this-test")
    monkeypatch.delenv("AI_CHAT_RECORD_MODE", raising=False)
    if value is not None:
        monkeypatch.setenv("AI_CHAT_RECORD_MODE", value)
    assert chat_record_mode(Settings()) == mode
    with caplog.at_level(logging.INFO):
        config.check_jwt_key_at_startup(Settings())
    assert caplog.text.count(f"Learner record in chats: AI_CHAT_RECORD_MODE={mode} on service=ai_service.") == 1
    assert ("AI_CHAT_RECORD_MODE is not one of enforce|log" in caplog.text) is (not known)


def test_a_setting_that_is_missing_enforces():
    assert chat_record_mode(SimpleNamespace()) == "enforce"
    assert chat_record_mode(SimpleNamespace(ai_chat_record_mode=None)) == "enforce"


# ── what is loaded about the learner ─────────────────────────────────────────

class NoDatabase:
    def __getattr__(self, name):
        raise AssertionError(f"the database was asked: {name}")


def test_the_context_has_nothing_of_the_learner_without_the_record():
    context = asyncio.run(ContextResolverService(NoDatabase()).resolve_context(
        "general", {"name": "Home"}, USER, INST))
    assert context["user_details"] == {"name": None, "email": None}
    assert context["user_performance"]["strengths"] == context["user_performance"]["weaknesses"] == []
    assert context["context_data"] == {"name": "Home"}  # what the page shows stays


def test_the_context_has_the_learner_with_the_record(monkeypatch):
    async def details(self, user_id):
        return {"name": "Asha", "email": None, "asked": user_id}

    async def performance(self, user_id, institute_id):
        return {"strengths": [], "weaknesses": [], "asked": (user_id, institute_id)}

    monkeypatch.setattr(ContextResolverService, "_fetch_user_details", details)
    monkeypatch.setattr(ContextResolverService, "_fetch_user_performance", performance)
    context = asyncio.run(ContextResolverService(None).resolve_context("general", {}, USER, INST, record_open=True))
    assert context["user_details"]["asked"] == USER
    assert context["user_performance"]["asked"] == (USER, INST)


# ── tools ────────────────────────────────────────────────────────────────────

def test_the_tools_without_the_record_are_a_fixed_short_list():
    assert RECORD_FREE_TOOLS == {"create_practice_quiz", "show_steps", "make_flashcards"}
    assert set(_tool_names(RECORD_FREE_TOOL_DEFINITIONS)) == RECORD_FREE_TOOLS
    assert RECORD_FREE_TOOLS < set(_tool_names(TOOL_DEFINITIONS))


def test_no_other_tool_runs_without_the_record():
    manager = ToolManagerService(NoDatabase(), institute_id=INST, user_id=USER)  # closed unless said otherwise
    ran = []

    def executor(name):
        async def run(args):
            ran.append(name)
            return "ran"
        return run

    manager.executors = {name: executor(name) for name in manager.executors}
    for name in manager.executors:
        result = asyncio.run(manager.execute_tool(name, {"user_id": USER}))
        assert result == ("ran" if name in RECORD_FREE_TOOLS else RECORD_CLOSED_RESULT), name
    assert set(ran) == RECORD_FREE_TOOLS - {"create_practice_quiz"}  # that one the chat runs itself
    assert asyncio.run(manager.execute_tool("made_up", {})) == RECORD_CLOSED_RESULT

    ran.clear()
    manager.record_open = True
    for name in manager.executors:
        assert asyncio.run(manager.execute_tool(name, {})) == "ran"
    assert set(ran) == set(manager.executors)


# ── a typed question ─────────────────────────────────────────────────────────

@pytest.mark.parametrize("meta", NOT_CONFIRMED)
def test_a_turn_without_confirmation_gets_the_chat_without_the_record(monkeypatch, patched, resolver_calls, meta):
    calls, use_resolver = resolver_calls
    world = World(user_meta=meta)
    Course(monkeypatch, world, active=False, mode="off")
    llm = ScriptedLLM([{"content": "Light becomes sugar."}])
    svc = patched(world, llm)
    use_resolver()
    _run(svc)
    prompt = llm.calls[0]["messages"][0]["content"]
    assert calls == [False]
    assert llm.calls[0]["tools"] is RECORD_FREE_TOOL_DEFINITIONS
    assert prompt.endswith(mod._RECORD_CLOSED_GUIDANCE)
    assert "You do not know the student's name; never guess one." in prompt and "address them by name" not in prompt
    assert world.of_type("assistant")[-1].content == "Light becomes sugar."


def test_a_confirmed_turn_keeps_everything(monkeypatch, patched, resolver_calls):
    calls, use_resolver = resolver_calls
    world = World(user_meta=CONFIRMED)
    Course(monkeypatch, world, active=False, mode="off")
    llm = ScriptedLLM([{"content": "Light becomes sugar."}])
    svc = patched(world, llm)
    use_resolver()
    _run(svc)
    prompt = llm.calls[0]["messages"][0]["content"]
    assert calls == [True]
    assert llm.calls[0]["tools"] is TOOL_DEFINITIONS
    assert "The student's name is Asha Rao; address them by name naturally." in prompt
    assert mod._RECORD_CLOSED_GUIDANCE not in prompt


def test_log_mode_keeps_everything_but_the_course_content(monkeypatch, patched, resolver_calls, log_mode):
    calls, use_resolver = resolver_calls
    world = World(user_meta={})
    course = Course(monkeypatch, world, active=True, mode="on")
    llm = ScriptedLLM([{"content": "Light becomes sugar."}])
    svc = patched(world, llm)
    use_resolver()
    _run(svc)
    assert calls == [True] and llm.calls[0]["tools"] is TOOL_DEFINITIONS
    assert not course.touched


@pytest.mark.parametrize("name", ["get_my_results", "get_learning_progress", "ask_teacher", "get_student_feedback"])
def test_a_lookup_called_from_memory_is_not_run(monkeypatch, patched, name):
    world = World(user_meta={})
    Course(monkeypatch, world, active=False, mode="off")
    llm = ScriptedLLM([{"tool_calls": [_tool_call(name, "{}")]}, {"content": "I can't see your account here."}])
    svc = patched(world, llm)
    opened = []

    class Manager(ToolManagerService):
        def __init__(self, db, **kw):
            opened.append(kw["record_open"])
            super().__init__(NoDatabase(), **kw)

    monkeypatch.setattr(mod, "ToolManagerService", Manager)
    monkeypatch.setattr(mod, "LearningAnalyticsService", lambda db: SimpleNamespace(track_doubt=lambda **kw: None))
    events = _run(svc)
    (result,) = world.of_type("tool_result")
    assert opened == [False] and result.content == RECORD_CLOSED_RESULT
    assert world.of_type("assistant")[-1].content == "I can't see your account here."
    assert not [e for e in events if e["event"] == "error"]


@pytest.mark.parametrize("meta, tracked", [({}, 0), (CONFIRMED, 1)])
def test_a_doubt_is_noted_only_for_a_confirmed_learner(monkeypatch, patched, meta, tracked):
    world = World(user_meta={**meta, "intent": MessageIntent.DOUBT.value})
    Course(monkeypatch, world, active=False, mode="off")
    svc = patched(world, ScriptedLLM([{"content": "Here is why."}]))
    noted = []
    monkeypatch.setattr(mod, "LearningAnalyticsService",
                        lambda db: SimpleNamespace(track_doubt=lambda **kw: noted.append(kw["user_id"])))
    _run(svc)
    assert noted == [USER] * tracked


@pytest.mark.parametrize("meta, written", [({}, 0), (CONFIRMED, 1)])
def test_a_quiz_is_marked_for_everybody_but_counts_only_for_a_confirmed_learner(monkeypatch, patched, meta, written):
    world = World(user_meta={**meta, "quiz_submission": {"quiz_id": "q1", "answers": {"a": 0}}})
    Course(monkeypatch, world, active=False, mode="off")
    svc = patched(world, ScriptedLLM([]))
    svc._active_quizzes = {SESSION: QuizData(quiz_id="q1", title="Plants", topic="plants", questions=[], total_questions=1)}
    scores, points = [], []

    class Quiz:
        def __init__(self, client):
            pass

        async def evaluate_quiz(self, **kw):
            return QuizFeedback(quiz_id="q1", score=1, total=1, percentage=100.0, passed=True,
                                question_feedback=[], overall_feedback="Well done")

    async def award(user_id, *rest):
        points.append(user_id)
        return {"awarded": True, "points": 5}

    monkeypatch.setattr(mod, "QuizService", Quiz)
    monkeypatch.setattr(mod, "ChatQuizStateRepository", lambda db: SimpleNamespace(delete=lambda **kw: None))
    monkeypatch.setattr(learner_tools, "award_tutor_quiz_points", award)
    monkeypatch.setattr(mod, "LearningAnalyticsService",
                        lambda db: SimpleNamespace(track_quiz_score=lambda **kw: scores.append(kw["user_id"])))
    _run(svc)
    (feedback,) = world.of_type("quiz_feedback")
    assert "**Score:** 1/1" in feedback.content  # the learner sees the result either way
    assert ("points" in feedback.meta_data) is bool(written)
    assert scores == points == [USER] * written


# ── the greeting ─────────────────────────────────────────────────────────────

@pytest.mark.parametrize("verified, name", [(False, False), ("yes", False), (True, True)])
def test_the_greeting_has_the_name_only_for_a_confirmed_caller(monkeypatch, patched, resolver_calls, verified, name):
    calls, use_resolver = resolver_calls
    world = World()
    svc = patched(world, ScriptedLLM([]))
    use_resolver()
    monkeypatch.setattr(mod.ChatMessageRepository, "get_messages_by_session",
                        lambda self, session_id=None, after_message_id=None: [], raising=False)
    monkeypatch.setattr("app.services.platform_settings_service.get_platform_setting",
                        lambda key, default=None, **kw: default)

    async def first_event():
        stream = svc.stream_session(SESSION, caller_verified=verified)
        try:
            return await stream.__anext__()
        finally:
            await stream.aclose()

    event = asyncio.run(first_event())
    assert calls == [name]
    assert event["data"]["content"].startswith("Hi Asha! 👋" if name else "Hi! 👋")


def test_without_the_record_the_greeting_is_never_left_to_the_model(monkeypatch, patched, resolver_calls):
    _calls, use_resolver = resolver_calls
    world = World()
    svc = patched(world, ScriptedLLM([]))
    use_resolver()
    monkeypatch.setattr("app.services.platform_settings_service.get_platform_setting", lambda key, default=None, **kw: True)
    svc._make_llm_client = lambda keys: pytest.fail("the model was asked")

    async def events():
        return [e async for e in svc._stream_greeting_generation(SESSION, USER, INST)]

    (event,) = asyncio.run(events())
    assert event["data"]["content"].startswith("Hi! 👋")


@pytest.mark.parametrize("caller, expected", [
    (ChatCaller(anonymous_reason="missing"), False),
    (ChatCaller(anonymous_reason="invalid"), False),
    (ChatCaller(user_id="someone-else", institute_ids=frozenset({INST})), False),
    (ChatCaller(user_id=USER, institute_ids=frozenset({"other-inst"})), False),
    (ChatCaller(user_id=USER, institute_ids=frozenset({INST})), True),
])
def test_the_stream_route_says_who_is_listening(monkeypatch, caller, expected):
    service = RecordingService()
    heard = []

    async def stream_session(session_id, caller_verified):
        heard.append((session_id, caller_verified))
        yield {"event": "status", "data": {}}

    service.stream_session = stream_session
    response = _client(monkeypatch, caller, service).get(f"/chat-agent/session/{SESSION}/stream")
    assert response.status_code == 200 and "event: status" in response.text
    assert heard == [(SESSION, expected)]


# ── a voice call ─────────────────────────────────────────────────────────────

class VoiceResolver:
    def __init__(self):
        self.calls = []

    async def resolve_context(self, *, record_open=False, **kw):
        self.calls.append(record_open)
        performance = {"strengths": [{"topic": "Optics"}], "weaknesses": []} if record_open else {}
        return {"context_data": {"name": "Heat"}, "user_performance": performance,
                "user_details": {"name": "Asha" if record_open else None}}


@pytest.mark.parametrize("mode", ["voice_doubt", "voice_interview", "voice_oral_test", "text"])
@pytest.mark.parametrize("verified", [False, True])
def test_a_call_knows_the_learner_only_when_confirmed(monkeypatch, mode, verified):
    monkeypatch.setattr(vss.settings_store, "learner_gate", lambda inst: SimpleNamespace(active=False, mode="off"))
    svc = make_service(mode)
    svc.context_resolver = VoiceResolver()
    asyncio.run(svc.process_voice_turn(session_id=SESSION, transcript="How am I doing?", user_id=USER,
                                       institute_id=INST, caller_verified=verified))
    (call,) = svc.llm_client.calls
    prompt = call["messages"][0]["content"]
    assert svc.context_resolver.calls == [verified]
    assert ("Asha" in prompt and "Optics" in prompt) is verified
    assert "None" not in prompt
    on_topic = mode in vss.TOOL_FREE_VOICE_MODES
    assert (call["tools"] is vss.VOICE_LEARNER_TOOLS) is (verified and not on_topic)
    assert (vss.VOICE_TOOLS_RULE in prompt) is (verified and not on_topic)
    assert (vss.VOICE_RECORD_CLOSED_RULE in prompt) is (not verified and not on_topic)


@pytest.mark.parametrize("verified", [False, True])
def test_a_call_opens_with_the_name_only_when_confirmed(verified):
    svc = make_service("voice_doubt")
    svc.context_resolver = VoiceResolver()
    asyncio.run(svc.generate_opening_turn(session_id=SESSION, user_id=USER, institute_id=INST, caller_verified=verified))
    (call,) = svc.llm_client.calls
    assert svc.context_resolver.calls == [verified]
    assert ("Greet them by name" in call["messages"][1]["content"]) is verified
    assert ("Asha" in call["messages"][0]["content"]) is verified


def test_a_lookup_on_a_call_without_confirmation_is_not_run():
    svc = make_service("voice_doubt")
    for name in vss.VOICE_LEARNER_TOOL_NAMES:
        assert asyncio.run(svc._run_voice_tool(tool_call(name, {}), USER, INST)) == RECORD_CLOSED_RESULT


@pytest.mark.parametrize("token, expected", [("good", True), ("other-inst", False), (None, False)])
def test_the_socket_passes_the_confirmation_to_the_opening_line(monkeypatch, socket_env, token, expected):
    from fastapi import FastAPI
    from fastapi.testclient import TestClient

    opened = []

    async def generate_opening_turn(**kw):
        opened.append(kw["caller_verified"])

    socket_env.generate_opening_turn = generate_opening_turn
    monkeypatch.setattr(voice_agent, "get_platform_setting", lambda key, default=None, db=None: default)
    app = FastAPI()
    app.include_router(voice_agent.router)
    with TestClient(app) as client, client.websocket_connect(f"/chat-agent/session/{SESSION}/voice") as ws:
        assert ws.receive_json()["type"] == "ready"
        if token is not None:
            ws.send_text(json.dumps({"type": "auth", "token": token}))
        ws.send_text(json.dumps({"type": "config", "language": "en-IN", "voice": "shubh"}))
        assert ws.receive_json()["type"] == "audio_end"
    assert opened == [expected]
