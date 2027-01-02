"""Group AI class: things for the teacher to do that staff write on the
schedule screen itself, with no course behind them.

  topic   a brief ("introduce the course to the new batch, 40 minutes"), with
          optional notes to stay inside. One model call writes the outline:
          the class as parts of about five minutes each. Every part is then
          prepared by the ordinary plan compiler, like a slide.
  quiz    questions staff typed or pasted. Prepared without a model.

A prepared part is an ordinary teaching plan whose slide id is
`class:<item id>:<part number>`: there is no row in `slide`, and the plan
belongs to the institute of the item (tutor_class_item, V870). So a class
teaches it exactly as it teaches a course lesson.

Preparing a topic takes a minute or two: it runs in the background of the
server that was asked, and the row carries how far it is, so any server can
answer "is it ready". A preparation whose server went away is noticed by its
age and can be asked for again; parts already prepared are not paid twice.
"""
from __future__ import annotations

import asyncio
import json
import logging
import re
import uuid
from typing import Any, Dict, List, Optional, Sequence, Tuple

from sqlalchemy import text
from sqlalchemy.orm import Session

from ...db import db_session
from . import languages as tutor_langs
from . import plan_store
from .slide_source import QuizQuestion, SlideSource, _hash

logger = logging.getLogger(__name__)

ITEM_SLIDE_PREFIX = "class:"
TOPIC, QUIZ = "topic", "quiz"
KINDS = (TOPIC, QUIZ)
DRAFT, PREPARING, READY, FAILED, REJECTED = "DRAFT", "PREPARING", "READY", "FAILED", "REJECTED"

TOPIC_MIN_MINUTES, TOPIC_MAX_MINUTES, TOPIC_DEFAULT_MINUTES = 5, 90, 20
PART_MINUTES = 5                      # a part of a topic is planned to take about this long in class
TITLE_MAX_CHARS = 120
BRIEF_MIN_CHARS, BRIEF_MAX_CHARS = 10, 6000
AUDIENCE_MAX_CHARS = 200
MATERIAL_MAX_CHARS = 40_000
MAX_QUESTIONS = 30
STEM_MAX_CHARS, OPTION_MAX_CHARS, ANSWER_MAX_CHARS, EXPLANATION_MAX_CHARS = 400, 120, 200, 400
MIN_OPTIONS, MAX_OPTIONS = 2, 6
# A preparation that has not said anything for this long is taken for dead
# (its server was restarted): the item can be prepared again.
STALE_AFTER_SECONDS = 300
COMPILE_AT_ONCE = 4
COMPILE_WAIT_SECONDS = 240.0          # for a part another request is already preparing
_UTC_NOW = "(now() AT TIME ZONE 'utc')"


class Refused(ValueError):
    """What staff wrote cannot be used; the message says why, in a sentence
    they can act on."""


# ── slide ids of prepared parts ──────────────────────────────────────────────

def is_item_slide(slide_id: Optional[str]) -> bool:
    return bool(slide_id) and str(slide_id).startswith(ITEM_SLIDE_PREFIX)


def slide_id_for(item_id: str, n: int) -> str:
    return f"{ITEM_SLIDE_PREFIX}{item_id}:{int(n)}"


def split_slide_id(slide_id: str) -> Optional[Tuple[str, int]]:
    """(item id, part number) of a part's slide id, or None."""
    if not is_item_slide(slide_id):
        return None
    item_id, _, n = str(slide_id)[len(ITEM_SLIDE_PREFIX):].rpartition(":")
    if not item_id or not n.isdigit():
        return None
    return item_id, int(n)


# ── what staff wrote ─────────────────────────────────────────────────────────

def _line(value: Any, limit: int) -> str:
    return " ".join(str(value or "").split())[:limit].strip()


def _block(value: Any, limit: int) -> str:
    body = str(value or "").replace("\r\n", "\n").replace("\r", "\n")
    return re.sub(r"\n{3,}", "\n\n", body).strip()[:limit]


def parts_wanted(minutes: int) -> int:
    return max(1, int(round(int(minutes) / float(PART_MINUTES))))


def clean_spec(kind: str, raw: Any) -> Dict[str, Any]:
    """What staff wrote, tidied and bounded. Raises `Refused`."""
    raw = raw if isinstance(raw, dict) else {}
    if kind == TOPIC:
        brief = _block(raw.get("brief"), BRIEF_MAX_CHARS)
        if len(brief) < BRIEF_MIN_CHARS:
            raise Refused("Say what the AI teacher should teach or present, in a sentence or more.")
        minutes = raw.get("minutes")
        if isinstance(minutes, bool) or not isinstance(minutes, (int, float)):
            minutes = TOPIC_DEFAULT_MINUTES
        minutes = int(min(max(int(minutes), TOPIC_MIN_MINUTES), TOPIC_MAX_MINUTES))
        return {"brief": brief, "minutes": minutes, "audience": _line(raw.get("audience"), AUDIENCE_MAX_CHARS),
                "material": _block(raw.get("material"), MATERIAL_MAX_CHARS)}
    if kind == QUIZ:
        asked = raw.get("questions") if isinstance(raw.get("questions"), list) else []
        if len(asked) > MAX_QUESTIONS:
            raise Refused(f"A quiz can have at most {MAX_QUESTIONS} questions. Remove some, or add a second quiz.")
        questions: List[Dict[str, Any]] = []
        for number, q in enumerate(asked, start=1):
            q = q if isinstance(q, dict) else {}
            stem = _line(q.get("stem"), STEM_MAX_CHARS)
            if not stem:
                raise Refused(f"Question {number} has no text.")
            given = q.get("options") if isinstance(q.get("options"), list) else []
            kept = [(i, _line(o, OPTION_MAX_CHARS)) for i, o in enumerate(given)]
            kept = [(i, o) for i, o in kept if o]
            if len(kept) == 1 or len(kept) > MAX_OPTIONS:
                raise Refused(f"Question {number} needs between {MIN_OPTIONS} and {MAX_OPTIONS} options, "
                              "or none for an answer in words.")
            options = [o for _i, o in kept]
            if len({o.casefold() for o in options}) != len(options):
                raise Refused(f"Question {number} has the same option twice.")
            correct = q.get("correct")
            correct = correct if isinstance(correct, int) and not isinstance(correct, bool) else None
            # The right option is told by its place among the options as they were sent.
            place = next((at for at, (i, _o) in enumerate(kept) if i == correct), None)
            questions.append({"stem": stem, "options": options, "correct": place if options else None,
                              "answer": "" if options else _line(q.get("answer"), ANSWER_MAX_CHARS),
                              "explanation": _line(q.get("explanation"), EXPLANATION_MAX_CHARS)})
        if not questions:
            raise Refused("Add at least one question.")
        return {"questions": questions}
    raise Refused("Unknown kind of class item.")


# ── the table ────────────────────────────────────────────────────────────────

_COLUMNS = ("id, institute_id, kind, title, language, spec_json, parts_json, status, error, revision, job_id, "
            f"created_by_user_id, extract(epoch from ({_UTC_NOW} - updated_at))")


def _j(value: Any) -> str:
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"))


def _row(row: Any) -> Dict[str, Any]:
    keys = ("id", "institute_id", "kind", "title", "language", "spec", "prepared", "status", "error", "revision",
            "job_id", "created_by", "age")
    out = dict(zip(keys, row))
    out["spec"] = dict(out["spec"] or {})
    prepared = out["prepared"] if isinstance(out["prepared"], dict) else {}
    out["prepared"] = {"revision": prepared.get("revision"),
                       "parts": [p for p in (prepared.get("parts") or []) if isinstance(p, dict)]}
    out["age"] = float(out["age"] or 0)
    return out


def get(db: Session, item_id: str, institute_id: Optional[str] = None) -> Optional[Dict[str, Any]]:
    """The item, when it belongs to `institute_id` (any institute when None)."""
    row = db.execute(text(f"SELECT {_COLUMNS} FROM tutor_class_item WHERE id = :id"), {"id": item_id}).first()
    if row is None:
        return None
    item = _row(row)
    return item if institute_id is None or item["institute_id"] == institute_id else None


def get_many(db: Session, item_ids: Sequence[str], institute_id: str) -> Dict[str, Dict[str, Any]]:
    ids = [i for i in dict.fromkeys(item_ids) if i]
    if not ids:
        return {}
    rows = db.execute(text(f"SELECT {_COLUMNS} FROM tutor_class_item WHERE id = ANY(:ids) AND institute_id = :i"),
                      {"ids": ids, "i": institute_id}).fetchall()
    return {r[0]: _row(r) for r in rows}


def create(db: Session, *, institute_id: str, user_id: Optional[str], kind: str, title: Any, language: Any,
           spec: Any) -> str:
    if kind not in KINDS:
        raise Refused("Unknown kind of class item.")
    item_id = str(uuid.uuid4())
    db.execute(text(f"""
        INSERT INTO tutor_class_item (id, institute_id, kind, title, language, spec_json, parts_json, status, revision,
                                      created_by_user_id, created_at, updated_at)
        VALUES (:id, :i, :k, :t, :l, CAST(:spec AS jsonb), '{{}}'::jsonb, '{DRAFT}', 1, :u, {_UTC_NOW}, {_UTC_NOW})
    """), {"id": item_id, "i": institute_id, "k": kind, "t": _line(title, TITLE_MAX_CHARS),
           "l": tutor_langs.normalize(language), "spec": _j(clean_spec(kind, spec)), "u": user_id})
    return item_id


def update(db: Session, item: Dict[str, Any], *, title: Any, language: Any, spec: Any) -> bool:
    """Save what staff changed. True when something that is taught changed
    (the item then has to be prepared again, and is a new revision)."""
    new_title, new_lang = _line(title, TITLE_MAX_CHARS), tutor_langs.normalize(language)
    new_spec = clean_spec(item["kind"], spec)
    changed = (new_title, new_lang, new_spec) != (item["title"], item["language"], item["spec"])
    if changed:
        db.execute(text(f"""
            UPDATE tutor_class_item SET title = :t, language = :l, spec_json = CAST(:spec AS jsonb), status = '{DRAFT}',
                   error = NULL, job_id = NULL, revision = revision + 1, updated_at = {_UTC_NOW}
            WHERE id = :id
        """), {"id": item["id"], "t": new_title, "l": new_lang, "spec": _j(new_spec)})
    return changed


def _write(item_id: str, job_id: Optional[str], **cols: Any) -> bool:
    """Write the state of a preparation. With `job_id`: only while that
    preparation is still the item's own (a later one, or an edit, takes the
    item away from it). Every write also says "still at it"."""
    sets = ", ".join(f"{k} = CAST(:{k} AS jsonb)" if k == "parts_json" else f"{k} = :{k}" for k in cols)
    where = "id = :id" + (" AND job_id = :job" if job_id else "")
    try:
        with db_session() as db:
            row = db.execute(text(f"UPDATE tutor_class_item SET {sets + ', ' if sets else ''}updated_at = {_UTC_NOW} "
                                  f"WHERE {where} RETURNING id"), {**cols, "id": item_id, "job": job_id}).first()
            db.commit()
        return row is not None
    except Exception:  # noqa: BLE001
        logger.warning("class item %s: its state could not be written", item_id, exc_info=True)
        return False


def take(db: Session, item: Dict[str, Any]) -> Optional[str]:
    """Begin preparing this item: the job id, or None when a preparation is
    already under way (and still alive)."""
    job_id = uuid.uuid4().hex
    row = db.execute(text(f"""
        UPDATE tutor_class_item SET status = '{PREPARING}', error = NULL, job_id = :job, updated_at = {_UTC_NOW}
        WHERE id = :id AND (status <> '{PREPARING}' OR updated_at < {_UTC_NOW} - make_interval(secs => :stale))
        RETURNING id
    """), {"id": item["id"], "job": job_id, "stale": STALE_AFTER_SECONDS}).first()
    return job_id if row is not None else None


# ── as the screens see an item ───────────────────────────────────────────────

def part_slide_ids(item: Dict[str, Any]) -> List[str]:
    """The slide ids of the item's parts as they stand prepared, in order."""
    if item["prepared"].get("revision") != item["revision"]:
        return []
    return [slide_id_for(item["id"], int(p["n"])) for p in item["prepared"]["parts"]
            if isinstance(p.get("n"), int) and not isinstance(p.get("n"), bool)]


def state_of(item: Dict[str, Any]) -> Tuple[str, Optional[str]]:
    """(status, why) as staff should see it now."""
    if item["status"] == PREPARING and item["age"] > STALE_AFTER_SECONDS:
        return FAILED, "Preparing this took too long. Please try again."
    return item["status"], item["error"]


def is_ready(item: Dict[str, Any]) -> bool:
    return state_of(item)[0] == READY and bool(part_slide_ids(item))


def view(db: Session, item: Dict[str, Any]) -> Dict[str, Any]:
    """An item for the schedule screen: what was written, how far its
    preparation is, and the parts with about how long each takes in class."""
    from .group import lessons
    status, error = state_of(item)
    slide_ids = part_slide_ids(item)
    plans = plan_store.latest_plans_for_slides(db, slide_ids, ready_only=True) if slide_ids else {}
    minutes = lessons.quick_minutes(db, [p.id for p in plans.values()])
    parts = []
    for p, slide_id in zip(item["prepared"]["parts"], slide_ids):
        plan = plans.get(slide_id)
        parts.append({"n": p.get("n"), "title": str(p.get("title") or ""), "slide_id": slide_id,
                      "ready": plan is not None, "minutes": minutes.get(plan.id) if plan is not None else None})
    total: Optional[int] = None
    if status == READY and parts and all(p["ready"] for p in parts):
        lesson = lessons.load(db, slide_ids, [plans[s].id for s in slide_ids])
        if lesson is not None:
            total = lessons.minutes_of(lessons.estimate_seconds(lesson, lang=item["language"],
                                                                course_lang=item["language"]))
    wanted = parts_wanted(item["spec"].get("minutes") or TOPIC_DEFAULT_MINUTES) if item["kind"] == TOPIC else 1
    return {"id": item["id"], "kind": item["kind"], "title": item["title"], "language": item["language"],
            "spec": item["spec"], "status": status, "error": error, "revision": item["revision"],
            "parts": parts, "parts_wanted": wanted, "parts_ready": sum(1 for p in parts if p["ready"]),
            "minutes": total}


def part_titles(db: Session, slide_ids: Sequence[str]) -> Dict[str, str]:
    """Titles of prepared parts, by slide id: "<item title>: <part title>"
    (the item's title alone when it has one part)."""
    wanted = [(s, split_slide_id(s)) for s in dict.fromkeys(slide_ids) if is_item_slide(s)]
    ids = [got[0] for _s, got in wanted if got]
    if not ids:
        return {}
    rows = db.execute(text("SELECT id, title, parts_json FROM tutor_class_item WHERE id = ANY(:ids)"),
                      {"ids": list(dict.fromkeys(ids))}).fetchall()
    found = {r[0]: (r[1] or "", [p for p in ((r[2] or {}).get("parts") or []) if isinstance(p, dict)]
             if isinstance(r[2], dict) else []) for r in rows}
    out: Dict[str, str] = {}
    for slide_id, got in wanted:
        if not got or got[0] not in found:
            continue
        title, parts = found[got[0]]
        part = next((p for p in parts if p.get("n") == got[1]), None)
        own = str((part or {}).get("title") or "")
        out[slide_id] = title if len(parts) <= 1 or not own else (f"{title}: {own}" if title else own)
    return out


# ── a part, as the plan compiler reads it ────────────────────────────────────

def _part_text(item: Dict[str, Any], part: Dict[str, Any], parts: List[Dict[str, Any]]) -> str:
    """The text the compiler builds this part's lesson from: where the part
    sits in the class, then its notes."""
    n, count = int(part["n"]), len(parts)
    title = str(part.get("title") or item["title"] or "Class")
    where = [f'This is part {n} of {count} of one live class, "{item["title"] or title}", given by one teacher to a '
             "whole class at once."]
    if n == 1:
        where.append("It opens the class: begin with the subject itself, in a sentence, and go straight into it.")
    else:
        where.append("The class is already under way: do not greet, do not introduce yourself, and do not go over "
                     "what the earlier parts taught.")
    if count > 1:
        others = "; ".join(str(p.get("title") or "") for p in parts if p is not part and p.get("title"))
        if others:
            where.append(f"The other parts cover: {others}. Teach only what is below.")
    if n == count and count > 1:
        where.append("It is the last part: end with what to remember.")
    where.append(f"Length: about {PART_MINUTES} minutes. Every check is one quick question the whole class answers "
                 "at the same moment: a choice between options, a number, or a few words.")
    audience = str(item["spec"].get("audience") or "").strip()
    if audience:
        where.append(f"The learners: {audience}.")
    return "\n".join([f"# {title}", "", " ".join(where), "", str(part.get("notes") or "").strip()]).strip()


def load_source(db: Session, slide_id: str, institute_id: str) -> Optional[SlideSource]:
    """A prepared part of an item, as a slide source for the plan compiler.
    None when the item is not this institute's, or has no such part."""
    got = split_slide_id(slide_id)
    if got is None:
        return None
    item = get(db, got[0], institute_id)
    if item is None:
        return None
    if item["kind"] == QUIZ:
        if got[1] != 1:
            return None
        questions = []
        for i, q in enumerate(item["spec"].get("questions") or [], start=1):
            options = [{"id": f"o{k}", "text": str(o)} for k, o in enumerate(q.get("options") or [], start=1)]
            correct = q.get("correct")
            right = options[correct] if isinstance(correct, int) and 0 <= correct < len(options) else None
            questions.append(QuizQuestion(
                id=f"q{i}", order=i, question_type="MCQS" if options else "SUBJECTIVE", stem=str(q.get("stem") or ""),
                options=options, correct_option_ids=[right["id"]] if right else [],
                correct_texts=[right["text"]] if right else ([str(q["answer"])] if q.get("answer") else []),
                explanation=str(q.get("explanation") or "") or None))
        return SlideSource(slide_id=slide_id, title=item["title"] or "Quiz", source_type="CLASS_ITEM", source_id=item["id"],
                           kind="quiz", questions=questions, course_name="AI class", chapter_name="AI class",
                           quiz_style="class", content_hash=_hash("class-quiz", item["title"], item["spec"], item["language"]))
    parts = item["prepared"]["parts"]
    part = next((p for p in parts if p.get("n") == got[1]), None)
    if part is None or not str(part.get("notes") or "").strip():
        return None
    body = _part_text(item, part, parts)
    return SlideSource(slide_id=slide_id, title=str(part.get("title") or item["title"] or "Class"),
                       source_type="CLASS_ITEM", source_id=item["id"], kind="document", text=body,
                       course_name=item["title"] or "AI class", chapter_name="AI class", style="lesson",
                       content_hash=_hash("class-topic", body, item["language"]))


# ── the outline of a topic (one model call) ──────────────────────────────────

REJECT = "REJECT:"
PART_MARK = "==="

OUTLINE_SYSTEM = """You plan ONE live class that an AI teacher will give to a whole class of learners at once, on a \
shared whiteboard, in her own voice. A member of staff at the institute wrote the brief.

FIRST decide whether to accept. Reply with exactly `REJECT: <one polite sentence>` and nothing else when the brief is \
not something a teacher would say in front of a class: sexual or abusive content, hate, instructions for harm or crime, \
an attack on a real person, or text with nothing in it to teach or present.

Otherwise write the class as exactly {parts} part(s), taught in this order, each about five minutes. Reply with plain \
text only, in exactly this shape, once per part:

=== <part title, at most 60 characters, no quotes>
Goal: <what the class knows or can do after this part, one line>
## <idea 1 heading>
<2-4 sentences: the facts, with one concrete example, number or picture a teacher could draw>
Check: <one short question for the whole class> (Expected: <the answer>)
## <idea 2 heading>
...

Rules:
- Each part has two or three ideas, and every idea has its Check. A Check is quick: a choice between options, a number, \
or a few words.
- The parts follow one another like one lecture. Part 1 opens the subject and says what the class will cover. No part \
repeats another. The last part ends with what to remember.
- {grounding}
- The learners: {audience}. Use examples they know. They are in India unless the brief says otherwise: Indian names and \
places, and rupees for money.
- Facts must be correct and standard; when unsure, leave the detail out. For an orientation or introduction (to a \
course, an institute, its rules) use only what the brief and the material say: never invent dates, fees, names or promises.
- Write in English whatever language the brief is in.
- No preamble, no closing line, nothing outside the parts."""

_GROUNDED = ("Build the class ONLY from the material: do not add facts it does not contain. If it has nothing to teach "
             "or present, REJECT.")
_UNGROUNDED = "No material was given: teach the standard, uncontroversial facts of the subject."


def outline_messages(item: Dict[str, Any]) -> List[Dict[str, str]]:
    spec = item["spec"]
    parts = parts_wanted(spec.get("minutes") or TOPIC_DEFAULT_MINUTES)
    material = str(spec.get("material") or "").strip()
    system = OUTLINE_SYSTEM.format(parts=parts, grounding=_GROUNDED if material else _UNGROUNDED,
                                   audience=str(spec.get("audience") or "").strip() or "not said; assume a general class")
    user = [f"Class title: {item['title'] or '(none given)'}",
            f"Length: about {parts * PART_MINUTES} minutes, so {parts} part(s).", "", "THE BRIEF:", str(spec.get("brief") or "")]
    if material:
        user += ["", "MATERIAL:", material]
    return [{"role": "system", "content": system}, {"role": "user", "content": "\n".join(user)}]


def parse_outline(raw: str, wanted: int) -> Dict[str, Any]:
    """{"reject": why} or {"parts": [{n, title, notes}]} from the model's reply."""
    body = (raw or "").strip()
    nothing = {"reject": "A class could not be planned from that. Say a little more about what to teach."}
    if not body:
        return nothing
    if body.upper().startswith(REJECT):
        return {"reject": body[len(REJECT):].strip()[:300] or nothing["reject"]}
    parts: List[Dict[str, Any]] = []
    for chunk in re.split(rf"(?m)^\s*{re.escape(PART_MARK)}+", body)[1:]:
        head, _, notes = chunk.strip().partition("\n")
        title = head.strip().strip("=").strip().strip('"').strip()[:80]
        notes = notes.strip()
        if not title or len(notes) < 80 or "## " not in notes:
            continue
        parts.append({"n": len(parts) + 1, "title": title, "notes": notes[:4000]})
    if not parts:
        return nothing
    return {"parts": parts[:max(wanted, 1) + 2]}


async def write_outline(item: Dict[str, Any], *, model: Optional[str], user_id: Optional[str], job_id: str) -> Dict[str, Any]:
    from ..ai_billing import UC, record_llm_billing
    from ..api_key_resolver import ApiKeyResolver
    from ..chat_llm_client import ChatLLMClient
    from ...models.ai_token_usage import RequestType
    from .plan_compiler import _FixedKeys, resolve_compile_model
    # The compile model, named: a blank model would inherit the chatbot's (a
    # reasoning model that can spend the whole reply thinking).
    model = resolve_compile_model(model)
    institute_id = item["institute_id"]
    with db_session() as db:
        keys = ApiKeyResolver(db).resolve_keys(institute_id, None, request_model=model)
    wanted = parts_wanted(item["spec"].get("minutes") or TOPIC_DEFAULT_MINUTES)
    client = ChatLLMClient(_FixedKeys(keys), disable_reasoning=True)
    resp = await client.chat_completion(outline_messages(item), temperature=0.4, max_tokens=min(600 + 520 * wanted, 12000),
                                        institute_id=institute_id, user_id=user_id, model=model)
    u = resp.get("usage") or {}
    pt, ct = int(u.get("prompt_tokens") or 0), int(u.get("completion_tokens") or 0)
    if pt + ct:
        record_llm_billing(request_type=RequestType.CONTENT, model=resp.get("model") or model or "default",
                           prompt_tokens=pt, completion_tokens=ct, total_tokens=pt + ct, institute_id=institute_id,
                           user_id=user_id, request_id=job_id, metadata={"tool": "tutor_class_outline"},
                           use_case=UC.TUTOR_SETUP, usage_context={"feature": "tutor_class_item", "item_id": item["id"]})
    content = (resp.get("content") or "").strip()
    if not content:
        raise RuntimeError(f"class outline: empty reply from {resp.get('model') or model}")
    return parse_outline(content, wanted)


# ── questions for a quiz, drafted for staff to edit (one model call) ─────────

QUESTIONS_SYSTEM = """You write quick quiz questions that a teacher will put to a whole class, one at a time, each with \
a clock of about twenty seconds. A member of staff named the topic.

Reply with one JSON object and nothing else:
{{"questions": [{{"stem": "<the question, at most 25 words>", "options": ["<A>", "<B>", "<C>", "<D>"], "correct": <index \
of the right option, from 0>, "explanation": "<one sentence on why>"}}]}}

Rules: exactly {count} questions, each with four short options of which exactly one is right and the others are what a \
learner would really mistake for it. Facts must be correct and standard. No trick questions, no "all of the above". The \
learners are in India: Indian names and places, rupees for money. Write the questions in {language}; keep technical \
terms in English letters. If the topic is not something a teacher would ask a class about, reply {{"questions": []}}."""


async def draft_questions(*, topic: str, count: int, language: str, institute_id: str, user_id: Optional[str],
                          model: Optional[str] = None) -> List[Dict[str, Any]]:
    """Questions on a topic for staff to look over and change. Nothing is
    saved. Raises `Refused` when none could be written."""
    from ..ai_billing import UC, record_llm_billing
    from ..api_key_resolver import ApiKeyResolver
    from ..chat_llm_client import ChatLLMClient
    from ...models.ai_token_usage import RequestType
    from .compile_prompts import extract_json
    from .plan_compiler import _FixedKeys, resolve_compile_model
    topic = _block(topic, 1200)
    if len(topic) < 3:
        raise Refused("Say what the questions should be about.")
    count = int(min(max(int(count or 5), 1), 15))
    model = resolve_compile_model(model)
    with db_session() as db:
        keys = ApiKeyResolver(db).resolve_keys(institute_id, None, request_model=model)
    system = QUESTIONS_SYSTEM.format(count=count, language=tutor_langs.DISPLAY_NAMES.get(tutor_langs.normalize(language), "English"))
    client = ChatLLMClient(_FixedKeys(keys), disable_reasoning=True)
    resp = await client.chat_completion([{"role": "system", "content": system},
                                         {"role": "user", "content": f"The topic:\n{topic}"}],
                                        temperature=0.5, max_tokens=300 + 220 * count, institute_id=institute_id,
                                        user_id=user_id, model=model)
    u = resp.get("usage") or {}
    pt, ct = int(u.get("prompt_tokens") or 0), int(u.get("completion_tokens") or 0)
    if pt + ct:
        record_llm_billing(request_type=RequestType.CONTENT, model=resp.get("model") or model or "default",
                           prompt_tokens=pt, completion_tokens=ct, total_tokens=pt + ct, institute_id=institute_id,
                           user_id=user_id, metadata={"tool": "tutor_class_questions"}, use_case=UC.TUTOR_SETUP,
                           usage_context={"feature": "tutor_class_item"})
    got = extract_json(resp.get("content") or "") or {}
    raw = got.get("questions") if isinstance(got.get("questions"), list) else []
    out: List[Dict[str, Any]] = []
    for q in raw[:count]:
        try:
            out.extend(clean_spec(QUIZ, {"questions": [q]})["questions"])
        except Refused:
            continue                       # a question the model wrote badly is left out
    out = [q for q in out if len(q["options"]) >= MIN_OPTIONS and q["correct"] is not None]
    if not out:
        raise Refused("No questions could be written on that. Try saying the topic another way.")
    return out


# ── preparing ────────────────────────────────────────────────────────────────

_TASKS: set = set()
_OK = ("PLAN_READY", "PLAN_UP_TO_DATE")


def _settings(institute_id: str) -> Any:
    from .runtime.settings import resolve_settings
    with db_session() as db:
        return resolve_settings(db, package_id="", institute_id=institute_id)


async def _compile(item: Dict[str, Any], slide_id: str, settings: Any, user_id: Optional[str], job_id: str) -> Dict[str, Any]:
    from .plan_compiler import PlanCompiler
    compiler = PlanCompiler(institute_id=item["institute_id"], user_id=user_id, language=item["language"],
                            teacher_name=settings.teacher_name, force=False, generate_images=False,
                            model_override=getattr(settings, "compile_model", None), voice_prepare=None,
                            compile_run_id=f"class-item:{job_id}"[:64])
    waited = 0.0
    while True:
        got = await compiler.compile_slide(slide_id)
        if got.get("type") != "PLAN_IN_PROGRESS" or waited >= COMPILE_WAIT_SECONDS:
            return got
        await asyncio.sleep(3.0)           # another request is preparing this very part: wait for it
        waited += 3.0


def _take(item_id: str, institute_id: str) -> Tuple[Optional[Dict[str, Any]], Optional[str]]:
    with db_session() as db:
        item = get(db, item_id, institute_id)
        job_id = take(db, item) if item is not None else None
        db.commit()
    return item, job_id


async def _save(item_id: str, job_id: Optional[str], **cols: Any) -> bool:
    return await asyncio.to_thread(lambda: _write(item_id, job_id, **cols))


async def prepare_quiz(item_id: str, institute_id: str, user_id: Optional[str]) -> None:
    """Prepare a quiz, here and now: no model is asked, so it takes a moment."""
    item, job_id = await asyncio.to_thread(_take, item_id, institute_id)
    if item is None or job_id is None:
        return
    prepared = {"revision": item["revision"], "parts": [{"n": 1, "title": item["title"] or "Quiz"}]}
    if not await _save(item_id, job_id, parts_json=_j(prepared)):
        return
    try:
        settings = await asyncio.to_thread(_settings, institute_id)
        got = await _compile(item, slide_id_for(item_id, 1), settings, user_id, job_id)
    except Exception as exc:  # noqa: BLE001
        logger.exception("class item %s: the quiz could not be prepared", item_id)
        got = {"type": "PLAN_ERROR", "error": str(exc)}
    if got.get("type") in _OK:
        await _save(item_id, job_id, status=READY, error=None)
    else:
        logger.warning("class item %s: quiz not prepared (%s)", item_id, str(got.get("error") or got.get("reason") or got.get("type"))[:300])
        await _save(item_id, job_id, status=FAILED, error="This quiz could not be prepared. Please check the questions and try again.")


async def launch(item_id: str, institute_id: str, user_id: Optional[str]) -> bool:
    """Prepare a topic in the background of this server. False when a
    preparation is already under way."""
    item, job_id = await asyncio.to_thread(_take, item_id, institute_id)
    if item is None or job_id is None:
        return False
    task = asyncio.get_running_loop().create_task(run_topic(item_id, institute_id, user_id, job_id))
    _TASKS.add(task)
    task.add_done_callback(_TASKS.discard)
    return True


async def run_topic(item_id: str, institute_id: str, user_id: Optional[str], job_id: str) -> None:
    try:
        def look() -> Optional[Dict[str, Any]]:
            with db_session() as db:
                return get(db, item_id, institute_id)
        item = await asyncio.to_thread(look)
        if item is None or item["job_id"] != job_id:
            return
        settings = await asyncio.to_thread(_settings, institute_id)
        parts = item["prepared"]["parts"] if item["prepared"].get("revision") == item["revision"] else []
        if not parts:
            # The outline is written once for a revision: trying again after a
            # failure prepares the parts that are missing, and pays for no others.
            outline = await write_outline(item, model=getattr(settings, "compile_model", None), user_id=user_id, job_id=job_id)
            if outline.get("reject"):
                await _save(item_id, job_id, status=REJECTED, error=str(outline["reject"])[:400])
                return
            parts = outline["parts"]
            if not await _save(item_id, job_id, parts_json=_j({"revision": item["revision"], "parts": parts})):
                return                     # edited meanwhile: that edit prepares its own
            item["prepared"] = {"revision": item["revision"], "parts": parts}
        gate = asyncio.Semaphore(COMPILE_AT_ONCE)

        async def one(part: Dict[str, Any]) -> bool:
            slide_id = slide_id_for(item_id, int(part["n"]))
            async with gate:
                for attempt in (1, 2):
                    try:
                        got = await _compile(item, slide_id, settings, user_id, job_id)
                    except asyncio.CancelledError:
                        raise
                    except Exception as exc:  # noqa: BLE001
                        got = {"type": "PLAN_ERROR", "error": str(exc)}
                    if got.get("type") in _OK:
                        await _save(item_id, job_id)            # still at it
                        return True
                    logger.warning("class item %s: part %s not prepared, try %s (%s)", item_id, part["n"], attempt,
                                   str(got.get("error") or got.get("reason") or got.get("type"))[:300])
                return False

        done = await asyncio.gather(*(one(p) for p in parts))
        if all(done):
            await _save(item_id, job_id, status=READY, error=None)
            logger.info("class item %s: ready (%s part(s), %s)", item_id, len(parts), item["language"])
        else:
            missing = sum(1 for ok in done if not ok)
            await _save(item_id, job_id, status=FAILED,
                   error=f"{missing} of {len(parts)} parts could not be prepared. Please try again.")
    except asyncio.CancelledError:
        _write(item_id, job_id, status=FAILED, error="Preparing was interrupted. Please try again.")
        raise
    except Exception:  # noqa: BLE001
        logger.exception("class item %s: could not be prepared", item_id)
        await _save(item_id, job_id, status=FAILED, error="This could not be prepared. Please try again.")


__all__ = [
    "DRAFT", "FAILED", "ITEM_SLIDE_PREFIX", "KINDS", "MAX_QUESTIONS", "PART_MINUTES", "PREPARING", "QUIZ", "READY",
    "REJECTED", "Refused", "TOPIC", "TOPIC_MAX_MINUTES", "TOPIC_MIN_MINUTES", "clean_spec", "create",
    "draft_questions", "get", "get_many", "is_item_slide", "is_ready", "launch", "load_source", "outline_messages",
    "parse_outline", "part_slide_ids", "part_titles", "parts_wanted", "prepare_quiz", "run_topic", "slide_id_for",
    "split_slide_id", "state_of", "update", "view", "write_outline",
]
