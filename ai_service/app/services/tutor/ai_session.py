"""AI session slides: an AI-tutor session a teacher AUTHORS from a brief.

Tutor Mode converts existing slides (a PDF, a video) into lessons. An AI
session slide is designed as a tutor session from the start: the teacher
picks a MODE (teach, oral quiz, mock interview, role-play conversation,
explain-it-back), writes a brief, and sets the experience (text, voice,
voice + avatar), the limits (minutes and attempts per learner) and whether
the score counts toward completing the slide.

Storage: a DOCUMENT slide whose `document_slide.type` is AI_SESSION and whose
`data` / `published_data` is the JSON config below — the same shape as the
Poll / Flashcards / Discussion slides, so admin_core saves, publishes and
copies it with no change.

Runtime: every mode runs on the ordinary compiled-plan engine (the tutor has
no free-conversation loop; every turn is graded against a planned step). The
mode decides the compile style and the directions the brief carries; a
role-play is a planned scenario whose every step makes the learner speak.
"""
from __future__ import annotations

import json
import logging
from dataclasses import dataclass, field
from typing import Any, Dict, List, Optional

from sqlalchemy import text
from sqlalchemy.orm import Session

from . import languages as tutor_langs

logger = logging.getLogger(__name__)

DOC_TYPE = "AI_SESSION"
MODES = ("teach", "quiz", "interview", "roleplay", "explain")
EXPERIENCES = ("text", "voice", "avatar")
# mode → compile / live style (compile_prompts.STYLE_PERSONA, prompts.LIVE_PERSONA)
STYLE_FOR_MODE = {"teach": "lesson", "quiz": "interview", "interview": "interview", "roleplay": "practice", "explain": "practice"}
MODE_LABEL = {"teach": "Lesson", "quiz": "Oral quiz", "interview": "Mock interview", "roleplay": "Role-play conversation",
              "explain": "Explain it back"}
MIN_MINUTES, MAX_MINUTES, DEFAULT_MINUTES = 3, 60, 10
MAX_ATTEMPTS_CAP = 20
DEFAULT_PASS_MARK = 60
BRIEF_MAX_CHARS = 6000
MATERIAL_MAX_CHARS = 40000


class AttemptsExhausted(Exception):
    """The learner has used every attempt this slide allows."""


@dataclass
class AiSessionConfig:
    mode: str = "teach"
    brief: str = ""
    # Optional notes / question bank the session must stay inside.
    material: str = ""
    # The language being TAUGHT or spoken in the session (the plan language).
    language: str = "en"
    # Who the learner is ("A1 beginners", "final-year BCom students").
    level: str = ""
    experience: str = "voice"
    max_minutes: int = DEFAULT_MINUTES
    # 0 = unlimited.
    max_attempts: int = 0
    scored: bool = False
    pass_mark: int = DEFAULT_PASS_MARK
    # Offer the on-device attention (activeness) score.
    camera: bool = False
    steps: int = 0                      # 0 = let the compiler decide
    # The session's own teacher: a name and, for the animated experience, a
    # registered avatar. Blank = the course's Tutor Mode teacher, else any
    # avatar the institute may use.
    teacher_name: str = ""
    avatar_id: str = ""
    extras: Dict[str, Any] = field(default_factory=dict)

    @property
    def style(self) -> str:
        return STYLE_FOR_MODE.get(self.mode, "lesson")

    def public(self) -> Dict[str, Any]:
        """What the learner's screen may know (never the brief or material)."""
        return {"mode": self.mode, "mode_label": MODE_LABEL.get(self.mode, "Session"), "experience": self.experience,
                "max_minutes": self.max_minutes, "max_attempts": self.max_attempts, "scored": self.scored,
                "pass_mark": self.pass_mark if self.scored else None, "camera": self.camera, "language": self.language}


def _int(v: Any, default: int, lo: int, hi: int) -> int:
    try:
        return max(lo, min(hi, int(float(v))))
    except (TypeError, ValueError):
        return default


def _flag(v: Any) -> bool:
    return v is True or str(v).strip().lower() == "true"


def parse_config(raw: Any) -> Optional[AiSessionConfig]:
    """The config from a slide's JSON, clamped to safe values; None when the
    body is not an AI-session config at all."""
    if not raw:
        return None
    try:
        d = json.loads(raw) if isinstance(raw, str) else raw
    except (TypeError, ValueError):
        return None
    if not isinstance(d, dict):
        return None
    mode = str(d.get("mode") or "teach").strip().lower()
    experience = str(d.get("experience") or "voice").strip().lower()
    return AiSessionConfig(
        mode=mode if mode in MODES else "teach",
        brief=str(d.get("brief") or "").strip()[:BRIEF_MAX_CHARS],
        material=str(d.get("material") or "").strip()[:MATERIAL_MAX_CHARS],
        language=tutor_langs.normalize(d.get("language") or "en"),
        level=str(d.get("level") or "").strip()[:160],
        experience=experience if experience in EXPERIENCES else "voice",
        max_minutes=_int(d.get("max_minutes"), DEFAULT_MINUTES, MIN_MINUTES, MAX_MINUTES),
        max_attempts=_int(d.get("max_attempts"), 0, 0, MAX_ATTEMPTS_CAP),
        scored=_flag(d.get("scored")),
        pass_mark=_int(d.get("pass_mark"), DEFAULT_PASS_MARK, 1, 100),
        camera=_flag(d.get("camera")),
        steps=_int(d.get("steps"), 0, 0, 12),
        teacher_name=str(d.get("teacher_name") or "").strip()[:60],
        avatar_id=str(d.get("avatar_id") or "").strip()[:120],
    )


def ready_to_compile(cfg: AiSessionConfig) -> Optional[str]:
    """None when the config can be built into a session; else what is missing."""
    if len(cfg.brief) < 20 and len(cfg.material) < 200:
        return "Describe the session in a sentence or two, or add your material."
    return None


# ── the session's teacher ────────────────────────────────────────────────────

def apply_to_settings(db: Session, cfg: AiSessionConfig, settings: Any, institute_id: str) -> Any:
    """The course's tutor settings with this slide's teacher on top.

    "Voice with animated teacher" must show a face even on a course that never
    set one up in Tutor Mode (the slide offered the option, the course had no
    avatar, and the learner got a faceless default teacher): the slide's own
    avatar, else the course's, else the first avatar this institute may use
    (its own before stock). Any other experience shows no avatar at all."""
    if cfg.teacher_name:
        settings.teacher_name = cfg.teacher_name
    if cfg.experience != "avatar":
        settings.avatar_provider, settings.avatar_id = "none", None
        return settings
    from . import asset_registry
    try:
        wanted = [cfg.avatar_id, settings.avatar_id if settings.avatar_provider == "spatius" else None]
        picked = next((a for a in wanted if a and asset_registry.avatar_allowed(
            db, institute_id=institute_id, provider="spatius", avatar_id=a)), None)
        fallback_name = None
        rows = [a for a in asset_registry.visible(db, institute_id=institute_id, kind="avatar")
                if a.get("status") == "ready" and a.get("provider") == "spatius" and a.get("external_id")]
        if picked is None and rows:
            picked, fallback_name = rows[0]["external_id"], (rows[0].get("display_name") or "").replace("(stock)", "").strip()
        if picked:
            settings.avatar_provider, settings.avatar_id = "spatius", picked
            # The face's still picture, for the slide's start screen.
            settings.teacher_photo_url = next((a.get("preview_url") for a in rows if a["external_id"] == picked), None)
            # A face picked for the learner brings its own name unless the
            # slide or the course named the teacher.
            if fallback_name and not cfg.teacher_name and (settings.teacher_name or "Asha") == "Asha":
                settings.teacher_name = fallback_name.split(" ")[0][:60] or settings.teacher_name
        else:
            settings.avatar_provider, settings.avatar_id = "none", None
    except Exception:  # noqa: BLE001
        logger.warning("ai session avatar pick failed", exc_info=True)
    return settings


# ── the brief the compiler reads ─────────────────────────────────────────────

_MODE_DIRECTIONS = {
    "teach": (
        "This is an interactive one-to-one LESSON designed from the brief below (there is no source slide). Teach the "
        "topic in small steps on the whiteboard and check understanding after each."
    ),
    "quiz": (
        "This is an ORAL QUIZ (a viva). Do not teach first. Each concept is ONE question; the learner answers in "
        "their own words (an open spoken answer, never multiple choice). The question is asked ONCE, in the check "
        "`prompt`: `say` only announces it in a few words ('Question two.', 'Next, a harder one.') and must not "
        "contain a question of its own. Order the questions from easier to harder and cover the brief evenly. Put the "
        "model answer and what a full-marks answer must contain in the rubric; the examiner gives the right answer "
        "briefly only after the learner has tried."
    ),
    "interview": (
        "This is a MOCK INTERVIEW. You are the interviewer for the role or situation in the brief. Each concept is ONE "
        "interview question, asked once in the check `prompt` (`say` only sets it up and never asks a second "
        "question), realistic for that role, moving from warm-up to harder ones, with one follow-up style "
        "question that asks for a concrete example. The rubric says what a strong answer includes; feedback comes "
        "after the candidate answers. Keep the board minimal: the question and any givens only."
    ),
    "roleplay": (
        "This is a ROLE-PLAY CONVERSATION. You play the other person in the scene from the brief (a shopkeeper, a "
        "customer, a colleague, a stranger) and stay in character. Each concept is ONE turn of the conversation: `say` "
        "is ONLY the words your character actually speaks to the learner (one or two sentences, in the session "
        "language) — never a description of the scene, never 'here is my line', never coaching or stage directions; "
        "those belong on the board. The board shows the scene in a few words and two or three useful phrases for the "
        "learner's reply, and the check `prompt` is a short instruction for what the learner must now SAY to keep the "
        "conversation going. The rubric accepts any reply that does the job of the turn; note the phrases or grammar "
        "a good reply uses. Plan the scene as a natural arc: open, the main exchange, a small complication, close. "
        "Do not end with a recap question; the last turn is the end of the conversation."
    ),
    "explain": (
        "This is an EXPLAIN-IT-BACK session: the LEARNER is the teacher. Do not teach first and do not give the "
        "content away: `say` only names the part to explain and who they are explaining it to (one sentence), and the "
        "board shows just that part's heading or an unlabelled sketch — never the facts, labels or answers the learner "
        "is about to give. Each concept asks the learner to explain one part of the topic in their own words, as if to "
        "a younger student; the rubric lists the key points a good explanation must include, and the hint asks one "
        "probing question about a point they are likely to miss."
    ),
}


def source_text(cfg: AiSessionConfig, title: str) -> str:
    """The text handed to the plan compiler in place of a slide's content."""
    lang = tutor_langs.DISPLAY_NAMES.get(cfg.language, "English") if hasattr(tutor_langs, "DISPLAY_NAMES") else cfg.language
    parts: List[str] = [f"# {title.strip() or MODE_LABEL.get(cfg.mode, 'Session')}", "", _MODE_DIRECTIONS[cfg.mode]]
    facts = [f"Session language: {lang}."]
    if cfg.level:
        facts.append(f"Learner: {cfg.level}.")
    facts.append(f"Length: about {cfg.max_minutes} minutes"
                 + (f", in {cfg.steps} steps." if cfg.steps else "; plan as many steps as fit comfortably in that time."))
    if cfg.scored:
        facts.append("This session is SCORED: write each rubric so an answer can be marked fairly from 0 to 1.")
    parts += ["", " ".join(facts)]
    if cfg.brief:
        parts += ["", "## The teacher's brief", cfg.brief]
    if cfg.material:
        parts += ["", "## Material (stay inside it; do not add facts it does not contain)", cfg.material]
    return "\n".join(parts).strip()


# ── reading a slide's config ─────────────────────────────────────────────────

_CONFIG_SQL = text("""
    SELECT ds.type, ds.data, ds.published_data, sl.title
    FROM slide sl JOIN document_slide ds ON ds.id = sl.source_id
    WHERE sl.id = :s AND upper(coalesce(sl.source_type, '')) = 'DOCUMENT'
""")


def config_for_slide(db: Session, slide_id: Optional[str], *, published: bool = True) -> Optional[AiSessionConfig]:
    """The AI-session config of a slide, or None when it is another kind of
    slide. Learners get the published config; `published=False` reads the draft."""
    if not slide_id or str(slide_id).startswith("demo:"):
        return None
    try:
        r = db.execute(_CONFIG_SQL, {"s": slide_id}).first()
    except Exception:  # noqa: BLE001
        logger.warning("ai session config unreadable for slide %s", slide_id, exc_info=True)
        return None
    if not r or (r[0] or "").upper() != DOC_TYPE:
        return None
    return parse_config((r[2] or r[1]) if published else (r[1] or r[2]))


def slide_ids(db: Session, ids: List[str]) -> set:
    """Which of these slides are AI sessions (they are entered from their own
    slide card, never as the "next slide" of a tutor lesson)."""
    if not ids:
        return set()
    try:
        rows = db.execute(text("""
            SELECT sl.id FROM slide sl JOIN document_slide ds ON ds.id = sl.source_id
            WHERE sl.id = ANY(:ids) AND upper(coalesce(ds.type, '')) = 'AI_SESSION'
        """), {"ids": list(ids)}).fetchall()
        return {r[0] for r in rows}
    except Exception:  # noqa: BLE001
        logger.warning("ai session slide lookup failed", exc_info=True)
        return set()


# ── attempts ─────────────────────────────────────────────────────────────────

def attempts_used(db: Session, *, user_id: str, slide_id: str) -> int:
    """Sessions on this slide in which the learner answered at least once
    (opening the slide and leaving is not an attempt)."""
    n = db.execute(text("""
        SELECT count(*) FROM tutor_session
        WHERE user_id = :u AND started_slide_id = :s
          AND coalesce((summary_json::jsonb ->> 'turns')::int, 0) > 0
    """), {"u": user_id, "s": slide_id}).scalar()
    return int(n or 0)


def check_attempts(db: Session, cfg: AiSessionConfig, *, user_id: str, slide_id: str) -> int:
    """How many attempts are used; raises AttemptsExhausted at the limit."""
    used = attempts_used(db, user_id=user_id, slide_id=slide_id)
    if cfg.max_attempts and used >= cfg.max_attempts:
        raise AttemptsExhausted(
            f"You have used all {cfg.max_attempts} attempt{'s' if cfg.max_attempts != 1 else ''} for this session.")
    return used


# ── scoring ──────────────────────────────────────────────────────────────────

def score_session(first_scores: Dict[str, float], total_steps: int, cfg: AiSessionConfig) -> Dict[str, Any]:
    """The session's result from the FIRST answer to each step (a hint after
    a wrong answer helps the learner, not the mark); a step never answered
    counts as zero. `score` is 0-100."""
    total = max(int(total_steps or 0), len(first_scores), 1)
    points = sum(max(0.0, min(1.0, float(v))) for v in first_scores.values())
    score = int(round(100.0 * points / total))
    out: Dict[str, Any] = {"score": score, "answered": len(first_scores), "steps": total, "scored": cfg.scored}
    if cfg.scored:
        out["pass_mark"] = cfg.pass_mark
        out["passed"] = score >= cfg.pass_mark
    return out


def first_scores_of(db: Session, tutor_session_id: str) -> Dict[str, float]:
    rows = db.execute(text("""
        SELECT DISTINCT ON (concept_id) concept_id, score FROM tutor_concept_attempt
        WHERE tutor_session_id = :t AND score IS NOT NULL
          AND coalesce(action_taken, '') NOT IN ('skipped', 'revisit_ok', 'revisit_weak')
        ORDER BY concept_id, attempt_no, created_at
    """), {"t": tutor_session_id}).fetchall()
    return {str(r[0]): float(r[1]) for r in rows}


def result_for(db: Session, *, tutor_session_id: str, total_steps: int, cfg: AiSessionConfig) -> Dict[str, Any]:
    return score_session(first_scores_of(db, tutor_session_id), total_steps, cfg)


# ── the teacher's report ─────────────────────────────────────────────────────

def report(db: Session, *, slide_id: str, cfg: Optional[AiSessionConfig]) -> Dict[str, Any]:
    """Per learner on this slide: attempts, best and latest score, pass,
    minutes and when; plus the slide's totals."""
    rows = db.execute(text("""
        SELECT ts.id, ts.user_id, ts.started_at, ts.minutes_billed, ts.mode, ts.status, ts.chat_session_id,
               ts.summary_json::jsonb -> 'ai_result' AS result,
               coalesce((ts.summary_json::jsonb ->> 'turns')::int, 0) AS turns
        FROM tutor_session ts
        WHERE ts.started_slide_id = :s AND coalesce(ts.summary_json::jsonb ->> 'demo', 'false') <> 'true'
        ORDER BY ts.started_at DESC
        LIMIT 2000
    """), {"s": slide_id}).fetchall()
    learners: Dict[str, Dict[str, Any]] = {}
    for r in rows:
        if int(r[8] or 0) <= 0:
            continue                                    # opened and left: not an attempt
        res = r[7] if isinstance(r[7], dict) else (json.loads(r[7]) if isinstance(r[7], str) else None)
        score = res.get("score") if isinstance(res, dict) else None
        e = learners.setdefault(str(r[1]), {"user_id": str(r[1]), "attempts": 0, "minutes": 0, "best_score": None,
                                            "latest_score": None, "passed": False, "last_at": None, "sessions": []})
        e["attempts"] += 1
        e["minutes"] += int(r[3] or 0)
        if e["last_at"] is None:
            e["last_at"] = r[2].isoformat() if r[2] else None
            e["latest_score"] = score
        if score is not None and (e["best_score"] is None or score > e["best_score"]):
            e["best_score"] = score
        if isinstance(res, dict) and res.get("passed"):
            e["passed"] = True
        if len(e["sessions"]) < 10:
            e["sessions"].append({"tutor_session_id": r[0], "started_at": r[2].isoformat() if r[2] else None,
                                  "minutes": int(r[3] or 0), "mode": r[4], "score": score,
                                  "passed": bool(res.get("passed")) if isinstance(res, dict) and "passed" in res else None})
    people = list(learners.values())
    _attach_names(db, people)
    scores = [p["best_score"] for p in people if p["best_score"] is not None]
    return {
        "slide_id": slide_id, "config": cfg.public() if cfg else None,
        "totals": {"learners": len(people), "attempts": sum(p["attempts"] for p in people),
                   "minutes": sum(p["minutes"] for p in people),
                   "average_best_score": int(round(sum(scores) / len(scores))) if scores else None,
                   "passed": sum(1 for p in people if p["passed"]) if (cfg and cfg.scored) else None},
        "learners": sorted(people, key=lambda p: (p["last_at"] or ""), reverse=True),
    }


def _attach_names(db: Session, people: List[Dict[str, Any]]) -> None:
    """Learner names from admin_core's student table (auth tables live in another service)."""
    ids = [p["user_id"] for p in people]
    names: Dict[str, str] = {}
    if ids:
        try:
            for uid, name in db.execute(text("SELECT user_id, max(full_name) FROM student WHERE user_id = ANY(:ids) GROUP BY user_id"),
                                        {"ids": ids}).fetchall():
                names[str(uid)] = name or ""
        except Exception:  # noqa: BLE001
            logger.debug("ai session report: names unavailable", exc_info=True)
            db.rollback()
    for p in people:
        p["name"] = names.get(p["user_id"]) or "Learner"


def transcript(db: Session, *, tutor_session_id: str, slide_id: str) -> Optional[List[Dict[str, Any]]]:
    """One attempt's conversation, for the teacher; None when the session is not on this slide."""
    r = db.execute(text("SELECT chat_session_id FROM tutor_session WHERE id = :t AND started_slide_id = :s"),
                   {"t": tutor_session_id, "s": slide_id}).first()
    if not r or not r[0]:
        return None
    rows = db.execute(text("""
        SELECT message_type, content, created_at, metadata FROM chat_messages
        WHERE session_id = :c ORDER BY created_at LIMIT 600
    """), {"c": r[0]}).fetchall()
    out = []
    for mt, content, at, meta in rows:
        m = meta if isinstance(meta, dict) else {}
        out.append({"role": "learner" if mt == "user" else "teacher", "text": content,
                    "at": at.isoformat() if at else None, "kind": m.get("kind"), "score": m.get("score")})
    return out
