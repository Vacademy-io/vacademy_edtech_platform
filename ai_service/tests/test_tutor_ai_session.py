"""AI session slides: the config, the brief each mode builds, limits and scoring."""
from __future__ import annotations

import json
from types import SimpleNamespace

import pytest

from app.services.tutor import ai_session
from app.services.tutor import slide_source
from app.services.tutor.ai_session import AiSessionConfig


def _cfg(**kw):
    base = {"mode": "interview", "brief": "A mock interview for a junior accountant role at a mid-size firm.",
            "max_minutes": 12, "max_attempts": 2, "scored": True, "pass_mark": 70, "experience": "voice"}
    return ai_session.parse_config(json.dumps({**base, **kw}))


def test_parse_clamps_and_defaults():
    c = ai_session.parse_config(json.dumps({"mode": "nonsense", "experience": "hologram", "max_minutes": 999,
                                            "max_attempts": -3, "pass_mark": 400, "scored": "false", "language": "xx"}))
    assert (c.mode, c.experience, c.max_minutes, c.max_attempts, c.pass_mark, c.scored, c.language) == \
        ("teach", "voice", ai_session.MAX_MINUTES, 0, 100, False, "en")
    assert ai_session.parse_config("") is None and ai_session.parse_config("<p>html</p>") is None
    assert ai_session.parse_config("[1,2]") is None


def test_string_false_is_false():
    assert ai_session.parse_config('{"scored": "false", "camera": "true"}').scored is False
    assert ai_session.parse_config('{"camera": "true"}').camera is True


@pytest.mark.parametrize("mode,style", [("teach", "lesson"), ("quiz", "interview"), ("interview", "interview"),
                                        ("roleplay", "practice"), ("explain", "practice")])
def test_mode_picks_the_compile_style(mode, style):
    assert _cfg(mode=mode).style == style


def test_brief_carries_mode_directions_and_material():
    c = _cfg(mode="roleplay", brief="Ordering food at a restaurant in Berlin.", level="A1 beginners", material="Speisekarte: Suppe 5 Euro")
    t = ai_session.source_text(c, "Im Restaurant")
    assert t.startswith("# Im Restaurant") and "ROLE-PLAY CONVERSATION" in t and "stay in character" in t
    assert "A1 beginners" in t and "about 12 minutes" in t and "SCORED" in t
    assert "## The teacher's brief" in t and "Speisekarte" in t and "stay inside it" in t
    assert "do not teach first" in ai_session.source_text(_cfg(mode="quiz"), "Viva").lower()


def test_public_config_never_leaks_the_brief():
    pub = _cfg(material="the answer key").public()
    assert "brief" not in pub and "material" not in pub and "answer key" not in json.dumps(pub)
    assert pub["pass_mark"] == 70 and _cfg(scored=False).public()["pass_mark"] is None


def test_not_ready_without_a_brief():
    assert ai_session.ready_to_compile(_cfg(brief="short")) is not None
    assert ai_session.ready_to_compile(_cfg()) is None
    assert ai_session.ready_to_compile(_cfg(brief="", material="x" * 300)) is None


# ── scoring ──────────────────────────────────────────────────────────────────

def test_score_uses_first_answers_and_counts_unanswered_steps_as_zero():
    r = ai_session.score_session({"c1": 1.0, "c2": 0.5}, 4, _cfg())
    assert r == {"score": 38, "answered": 2, "steps": 4, "scored": True, "pass_mark": 70, "passed": False}
    assert ai_session.score_session({"c1": 0.9, "c2": 0.8}, 2, _cfg())["passed"] is True


def test_unscored_session_reports_a_score_but_no_pass():
    r = ai_session.score_session({"c1": 1.0}, 1, _cfg(scored=False))
    assert r["score"] == 100 and "passed" not in r and r["scored"] is False


def test_score_is_safe_on_empty_and_out_of_range():
    assert ai_session.score_session({}, 0, _cfg())["score"] == 0
    assert ai_session.score_session({"a": 7.0, "b": -2.0}, 2, _cfg())["score"] == 50


# ── attempts ─────────────────────────────────────────────────────────────────

class _DB:
    def __init__(self, scalar=None, row=None):
        self._scalar, self._row = scalar, row

    def execute(self, stmt, params=None):
        return SimpleNamespace(scalar=lambda: self._scalar, first=lambda: self._row, fetchall=lambda: [])


def test_attempt_limit():
    assert ai_session.check_attempts(_DB(scalar=1), _cfg(max_attempts=2), user_id="u", slide_id="s") == 1
    with pytest.raises(ai_session.AttemptsExhausted) as e:
        ai_session.check_attempts(_DB(scalar=2), _cfg(max_attempts=2), user_id="u", slide_id="s")
    assert "all 2 attempts" in str(e.value)
    assert ai_session.check_attempts(_DB(scalar=50), _cfg(max_attempts=0), user_id="u", slide_id="s") == 50   # unlimited


def test_config_for_slide_only_for_ai_session_documents():
    body = json.dumps({"mode": "quiz", "brief": "Viva on the French Revolution for class 9 students."})
    assert ai_session.config_for_slide(_DB(row=("AI_SESSION", "", body, "Viva")), "s1").mode == "quiz"
    assert ai_session.config_for_slide(_DB(row=("POLL", "", body, "Poll")), "s1") is None
    assert ai_session.config_for_slide(_DB(row=None), "s1") is None
    assert ai_session.config_for_slide(_DB(row=("AI_SESSION", "", body, "x")), "demo:abc") is None
    # learners see the published config; the editor may read the draft
    draft = json.dumps({"mode": "teach", "brief": "A lesson on the water cycle for class 5 students."})
    assert ai_session.config_for_slide(_DB(row=("AI_SESSION", draft, body, "x")), "s1").mode == "quiz"
    assert ai_session.config_for_slide(_DB(row=("AI_SESSION", draft, body, "x")), "s1", published=False).mode == "teach"


# ── the source the compiler gets ─────────────────────────────────────────────

def _doc(dtype, published):
    src = slide_source.SlideSource(slide_id="s1", title="Mock interview", source_type="DOCUMENT", source_id="d1", kind="other")
    slide_source._document(_DB(row=(dtype, "", published)), src, "d1")
    return src


def test_ai_session_slide_compiles_from_its_brief_in_the_mode_style():
    src = _doc("AI_SESSION", json.dumps({"mode": "interview", "brief": "Mock interview for a junior accountant role."}))
    assert src.kind == "document" and src.style == "interview" and "MOCK INTERVIEW" in src.text and src.content_hash


def test_ai_session_without_a_brief_is_not_compiled():
    src = _doc("AI_SESSION", json.dumps({"mode": "teach", "brief": ""}))
    assert src.kind == "other" and src.text_note


def test_other_document_types_are_untouched():
    assert _doc("HTML", "<p>Hello world, this is a lesson.</p>").style == "lesson"


# ── the session's teacher ────────────────────────────────────────────────────

def _settings(**kw):
    base = {"teacher_name": "Asha", "avatar_provider": "none", "avatar_id": None, "teacher_avatar_file_id": None}
    return SimpleNamespace(**{**base, **kw})


def _registry(monkeypatch, allowed=(), visible=()):
    from app.services.tutor import asset_registry
    monkeypatch.setattr(asset_registry, "avatar_allowed", lambda db, *, institute_id, provider, avatar_id: avatar_id in allowed)
    monkeypatch.setattr(asset_registry, "visible", lambda db, *, institute_id, kind=None: list(visible))


def test_animated_teacher_on_a_course_with_no_avatar_gets_the_institutes_own(monkeypatch):
    """The gap found on 2026-12-02: the slide offered the animated teacher, the
    course had none set up, and the learner got a faceless default."""
    _registry(monkeypatch, visible=[{"status": "requested", "provider": "spatius", "external_id": "", "display_name": "Mira"},
                                    {"status": "ready", "provider": "spatius", "external_id": "av-riya", "display_name": "Riya Jain"},
                                    {"status": "ready", "provider": "spatius", "external_id": "av-arjun", "display_name": "Arjun (stock)"}])
    s = ai_session.apply_to_settings(None, _cfg(experience="avatar"), _settings(), "inst")
    assert (s.avatar_provider, s.avatar_id, s.teacher_name) == ("spatius", "av-riya", "Riya")


def test_the_slides_own_teacher_wins(monkeypatch):
    _registry(monkeypatch, allowed={"av-arjun", "av-course"})
    s = ai_session.apply_to_settings(None, _cfg(experience="avatar", avatar_id="av-arjun", teacher_name="Herr Schmidt"),
                                     _settings(avatar_provider="spatius", avatar_id="av-course", teacher_name="Meera"), "inst")
    assert (s.avatar_id, s.teacher_name) == ("av-arjun", "Herr Schmidt")


def test_an_avatar_of_another_institute_is_never_used(monkeypatch):
    _registry(monkeypatch, allowed=set(), visible=[])
    s = ai_session.apply_to_settings(None, _cfg(experience="avatar", avatar_id="someone-elses"), _settings(), "inst")
    assert (s.avatar_provider, s.avatar_id) == ("none", None)


def test_voice_only_never_shows_a_face(monkeypatch):
    _registry(monkeypatch, allowed={"av-course"})
    s = ai_session.apply_to_settings(None, _cfg(experience="voice"), _settings(avatar_provider="spatius", avatar_id="av-course"), "inst")
    assert (s.avatar_provider, s.avatar_id) == ("none", None)


def test_a_new_attempt_clears_the_saved_place_in_the_slide(monkeypatch):
    """Second attempts opened at 'slide done' (score 0): the socket re-read the
    finished first attempt's place. start_session must clear it."""
    from app.services.tutor.runtime import session_service as svc
    import inspect
    src = inspect.getsource(svc.start_session)
    assert "prog.pop(target_slide" in src and src.index("prog.pop(target_slide") < src.index("resume_position(db, lesson, st)")
