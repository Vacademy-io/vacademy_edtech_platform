"""What a class teaches: the prepared lesson(s) picked on the schedule
screen, joined into one, and a fair guess at how long the class will run.

A class is given from the very lesson versions it was made with: a lesson
edited and prepared again while the class is running (or between a server
handing the class over and another picking it up) does not change the class
under its learners.
"""
from __future__ import annotations

import hashlib
import logging
from dataclasses import replace
from typing import Any, Dict, List, Optional, Sequence, Tuple

from sqlalchemy import text
from sqlalchemy.orm import Session

from ....models.teaching_plan import TeachingPlan
from .. import class_items, plan_store
from ..runtime import state as sm
from . import rounds

logger = logging.getLogger(__name__)

# Course lessons that can be picked for one class, and the most pieces a
# class is put together from once topics written on the schedule screen are
# counted in (a topic is prepared as several parts).
MAX_LESSONS = 8
MAX_PARTS = 40
# How fast the teacher's voice reads (same figure the one-to-one tutor uses),
# and what else a class spends time on. Used only to estimate, never to run.
SPOKEN_CHARS_PER_SECOND = 14.0
LINE_GAP_SECONDS = 1.3               # the pause before each spoken line (measured)
OPENING_SECONDS = 25                 # welcome, and the goodbye at the end
QUESTION_EXTRA_SECONDS = 18          # reading the question out, the reveal, the result line
GUESS_EXTRA_SECONDS = 10
TOPIC_EXTRA_SECONDS = 25             # leaderboard and a short round of doubts
# A room rarely uses the whole of a question's time: the clock stops when
# everyone has answered.
QUESTION_TIME_USED = 0.8


def slide_titles(db: Session, slide_ids: Sequence[str]) -> Dict[str, str]:
    ids = [s for s in dict.fromkeys(slide_ids) if s]
    if not ids:
        return {}
    rows = db.execute(text("SELECT id, title FROM slide WHERE id = ANY(:ids)"), {"ids": ids}).fetchall()
    # Parts of a topic or quiz written on the schedule screen have no slide: their own titles.
    return {**{r[0]: (r[1] or "") for r in rows}, **class_items.part_titles(db, ids)}


def ready_plans(db: Session, slide_ids: Sequence[str]) -> List[Tuple[str, TeachingPlan]]:
    """(slide id, its newest teachable plan) for each slide that has one, in
    the order given."""
    ids = [s for s in dict.fromkeys(slide_ids) if s][:MAX_PARTS]
    found = plan_store.latest_plans_for_slides(db, ids, ready_only=True)
    return [(sid, found[sid]) for sid in ids if sid in found]


def _lesson(db: Session, plan: TeachingPlan, title: str) -> Optional[sm.LessonPlan]:
    view = plan_store.plan_view(db, plan)
    view["slide_title"] = title
    lesson = sm.from_plan_view(view)
    return lesson if lesson.total_concepts > 0 else None


def merge(lessons: List[sm.LessonPlan]) -> sm.LessonPlan:
    """Several lessons taught one after the other, as one. The joined lesson
    has its own id, made from the versions inside it, so a class carried on
    by another server knows it has the same lesson in hand."""
    if len(lessons) == 1:
        return lessons[0]
    first = lessons[0]
    key = "|".join(f"{l.plan_id}:{l.version}" for l in lessons)
    topics = [t for l in lessons for t in l.topics]
    objectives = [o for l in lessons for o in l.objectives]
    return replace(first, plan_id="multi:" + hashlib.sha1(key.encode("utf-8")).hexdigest()[:24], version=1,
                   topics=topics, objectives=objectives, slide_title="", style="lesson", kind="lesson")


def open_lesson(title: str, language: str) -> sm.LessonPlan:
    """Nothing prepared: a person teaches this class in a meeting, and the AI
    teacher is there for questions and quizzes. One topic with nothing in it,
    so that wherever the class stands there is a topic to stand in."""
    return sm.LessonPlan(plan_id="open", slide_id="", version=1, language=language, objectives=[], slide_title=title,
                         topics=[sm.Topic(id="open", title="", order=0, concepts=[], summary_ops=[])])


def load(db: Session, slide_ids: Sequence[str], plan_ids: Sequence[str]) -> Optional[sm.LessonPlan]:
    """The lesson of a class: each slide from the plan version the class was
    made with, or its newest teachable one when that version is gone. None
    when nothing is left to teach."""
    titles = slide_titles(db, slide_ids)
    lessons: List[sm.LessonPlan] = []
    for i, slide_id in enumerate(list(slide_ids)[:MAX_PARTS]):
        plan = None
        wanted = plan_ids[i] if i < len(plan_ids) else None
        if wanted:
            plan = db.get(TeachingPlan, wanted)
            if plan is not None and plan.slide_id != slide_id:
                plan = None
        lesson = _lesson(db, plan, titles.get(slide_id, "")) if plan is not None else None
        if lesson is None:
            fresh = plan_store.latest_ready_plan(db, slide_id)
            if fresh is not None:
                if wanted:
                    logger.warning("class lesson: plan %s of slide %s is gone; using version %s", wanted, slide_id, fresh.version)
                lesson = _lesson(db, fresh, titles.get(slide_id, ""))
        if lesson is not None:
            lessons.append(lesson)
    return merge(lessons) if lessons else None


def _spoken_seconds(line: Optional[str], pace: float) -> float:
    n = len(" ".join((line or "").split()))
    if not n:
        return 0.0
    return n / (SPOKEN_CHARS_PER_SECOND * max(0.5, float(pace or 1.0))) + LINE_GAP_SECONDS


def estimate_seconds(lesson: sm.LessonPlan, *, lang: str, course_lang: str, quiz_seconds: Optional[Dict[str, Any]] = None,
                     guesses: bool = True, pace: float = 1.0) -> int:
    """About how long the class will take to give, start to finish."""
    quiz_seconds = quiz_seconds or {}

    def window(kind: str) -> float:
        return float(quiz_seconds.get(kind) or rounds.DEFAULT_SECONDS[kind]) * QUESTION_TIME_USED

    total = float(OPENING_SECONDS)
    for topic in lesson.topics:
        for concept in topic.concepts:
            if concept.is_media_task:
                continue
            total += _spoken_seconds(concept.narration(lang), pace)
            if guesses and concept.predict_text(lang, course_lang):
                total += window(rounds.POLL) + GUESS_EXTRA_SECONDS
            if concept.has_check:
                kind = str((concept.check or {}).get("type") or rounds.OPEN)
                total += window(kind if kind in (rounds.MCQ, rounds.NUMERIC) else rounds.OPEN) + QUESTION_EXTRA_SECONDS
        total += _spoken_seconds(topic.recap(lang, course_lang), pace) + TOPIC_EXTRA_SECONDS
    return int(round(total))


def minutes_of(seconds: float) -> int:
    return max(1, int(-(-float(seconds) // 60)))


def quick_minutes(db: Session, plan_ids: Sequence[str]) -> Dict[str, int]:
    """About how long each of these lessons takes as a class, from one
    query: for a picker that lists a whole course. (The estimate shown once
    lessons are chosen is the careful one, `estimate_seconds`.)"""
    ids = [p for p in dict.fromkeys(plan_ids) if p]
    if not ids:
        return {}
    rows = db.execute(text("""
        SELECT c.plan_id,
               COALESCE(SUM(char_length(COALESCE(c.say, ''))), 0),
               COALESCE(SUM(CASE WHEN COALESCE(c.check_json->>'type', 'none') <> 'none'
                                  AND COALESCE(c.check_json->>'prompt', '') <> '' THEN 1 ELSE 0 END), 0),
               COUNT(DISTINCT c.topic_id), COUNT(*)
        FROM teaching_concept c WHERE c.plan_id = ANY(:ids) GROUP BY c.plan_id
    """), {"ids": ids}).fetchall()
    question = rounds.DEFAULT_SECONDS[rounds.MCQ] * QUESTION_TIME_USED + QUESTION_EXTRA_SECONDS
    out: Dict[str, int] = {}
    for plan_id, chars, checks, topics, concepts in rows:
        seconds = (OPENING_SECONDS + float(chars or 0) / SPOKEN_CHARS_PER_SECOND + int(concepts or 0) * LINE_GAP_SECONDS
                   + int(checks or 0) * question + int(topics or 0) * (TOPIC_EXTRA_SECONDS + 8))
        out[plan_id] = minutes_of(seconds)
    return out


__all__ = ["MAX_LESSONS", "MAX_PARTS", "estimate_seconds", "load", "merge", "minutes_of", "quick_minutes", "ready_plans",
           "slide_titles"]
