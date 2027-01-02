"""Questions answered in writing, while the class goes on.

A learner types a question. When what was taught in this class settles it,
they get a short written answer within seconds, and nobody else sees it. When
it does not, the question goes the way every question goes (the room's list,
the teacher's voice, the assistant), and they are told so. Nothing that was
not taught here is answered here.

`mode`, which whoever runs the class can change at any moment:
  * off: the AI teacher writes nothing;
  * draft: she writes an answer for the assistant, who sends it or does not;
  * auto: she answers by herself. The assistant sees every answer, and can
    put one right.

What may come from a learner in trouble (`care.py`) goes to a person at once,
whatever the mode, and to nobody else; and so does what they type after it,
for a while: it may only make sense with it, and they may think that it goes
to the same people.

While a question is put to the class (read out, or open) nothing is looked at
and no answer goes out, hers or an assistant's: it must not help anybody with
that question. (What is for a learner in trouble never waits.)

The lesson never waits for this, and nothing that breaks here can stop it:
`note`, `heard`, `over`, `kick` and `end`, which it calls, start what is to be
done and return.
"""
from __future__ import annotations

import asyncio
import logging
import re
from dataclasses import replace
from functools import partial
from typing import Any, Coroutine, Dict, List, Optional, Tuple

from ..runtime.speech import NAME_TOKEN
from . import care, lines, typed
from .doubts import Doubt, private_detail
from .taught import HEARD, SAID, Taught

logger = logging.getLogger(__name__)

MODES = ("off", "draft", "auto")
AT_ONCE = 10                           # questions with the model at a time
TRIES = 2                              # a question nobody could look at this many times is the teacher's
ANSWER_SECONDS, CHECK_SECONDS = 15.0, 8.0
# This many calls in a row failed: for a while, questions go straight to the teacher.
FAILS_IN_A_ROW, FAILING_MS = 3, 60_000
FOLLOWS_MS = 5 * 60_000                # "but why?" this soon after an answer is about that answer
HEARD_FRESH_MS = 3 * 60_000            # nothing heard from the person teaching for this long: she does not know what they teach
REPLY_MAX_CHARS = 600                  # what an assistant may write
_REF = re.compile(r"[\w.:-]{1,40}", re.ASCII)      # a message's own name, as the app makes it
REFS_KEPT = 4                           # so many of them are kept for each learner: those of the last ones that were taken
SHOWN_ANSWERED, SHOWN_CHAT, SHOWN_TAKEN = 15, 10, 10      # on the assistants' screens, the newest
SHOWN_MINE = 20                        # of a learner's own, on a screen that comes in anew
SHOWN_PRIVATE = 10                     # ... and of their private messages, until they put them away
# Older than this one comes folded: somebody else may be looking at the screen by now. (The second: one a person has replied to.)
CARE_SHOWN_MS, CARE_REPLY_SHOWN_MS = 60_000, 10 * 60_000
GOES_ON_MS = 10 * 60_000               # what a learner types this soon after a private message, or a person's reply to it, goes with it
# The school's people are told of a learner in trouble: once in this long, whatever else that learner writes; and of
# all learners together not more often than the second (which is also how long after a failure it is tried again).
ALERT_COVERS_MS, ALERT_EVERY_MS = 10 * 60_000, 60_000
# What nobody has looked at when the class is over gets one quick look, for a learner in trouble.
LAST_LOOK_SECONDS, LAST_LOOK_BATCH, LAST_LOOK_ROWS = 4.0, 25, 200
UNHEARD = "a person from the school is teaching, and you do not know what they are saying"
UNKNOWN = ("not known, a person from the school decides it. (What THE LESSON PREPARED FOR THIS CLASS holds is there to answer from "
           "all the same.)")


def plain(d: Doubt) -> str:
    """Where a question stands, for an app that cannot show answers in
    writing: it knows waiting, shown, held and answered. One that is looked at
    alone is held: "waiting" says that the class will see it."""
    state = d.state
    if state == "reading":
        return "waiting" if d.with_ai else "held"
    return "held" if state in ("care", "chat") else state


class ClassAnswers:
    def __init__(self, engine: Any) -> None:
        self.engine = engine
        self.mode: str = engine.cfg.answers if engine.cfg.answers in MODES else "off"
        everyone = lines.say("everyone", engine.lang)
        self.taught = Taught(
            ((ti, ci), c.title or "", (c.narration(engine.lang) or "").replace(NAME_TOKEN, everyone), c.board_ops or [])
            for ti, topic in enumerate(engine.plan.topics) for ci, c in enumerate(topic.concepts) if not c.is_media_task)
        self._looks: set = set()                        # questions with the model
        self._tasks: set = set()                        # whatever else is under way
        self._worries: set = set()                      # ids being looked at because of their words
        self._ready: List[Tuple[Doubt, Dict[str, Any], int]] = []    # found out, still to be told
        # What an assistant wrote while a question is put to the class, by id: the question as its learners still have it.
        self._later: Dict[str, Doubt] = {}
        self._got: Dict[str, Dict[str, str]] = {}       # by learner: the last messages of theirs that were taken, `ref` -> question
        self._alerting = False                          # the school's people are being told of a private message
        self._alert_after = 0
        self._failed, self._failing_until = 0, 0
        self._heard_ms: Optional[int] = None
        self._closed = False

    @property
    def able(self) -> bool:
        brain = self.engine.brain
        return getattr(brain, "answer_covered", None) is not None and getattr(brain, "check_written", None) is not None

    @property
    def quiet(self) -> bool:
        """A question is being put to the class. (Not while its reading out
        stands still because a person took the room.)"""
        e = self.engine
        return e.round is not None or (e._putting > 0 and e._speaker is None)

    @property
    def written(self) -> bool:
        """A learner who asks now is answered in writing when it was taught:
        what every screen says beside the box for questions."""
        return self.mode == "auto" and self.able and not self._closed

    # ── what an answer may rest on ───────────────────────────────────────────

    def note(self, what: str, *args: Any, **kw: Any) -> None:
        """Something was taught: a `Taught` method, by name."""
        try:
            getattr(self.taught, what)(*args, **kw)
        except Exception:
            logger.exception("class %s: what was taught (%s) could not be noted", self.engine.cfg.class_id, what)

    def heard(self, said: str) -> None:
        """What the person teaching just said, from their own app."""
        self._heard_ms = self.engine.room.now_ms()
        self.note("heard", said)

    @property
    def unheard(self) -> bool:
        """A person from the school is teaching, and she has none of their words to go by."""
        e = self.engine
        if e.started_ms is None or (e._speaker is None and not (e._led and e._call is None)):
            return False
        return self._heard_ms is None or e.room.now_ms() - self._heard_ms > HEARD_FRESH_MS

    @property
    def place(self) -> int:
        """How far the class is; -1 when she cannot know."""
        return -1 if self.unheard else self.taught.moves

    def about(self) -> List[str]:
        """Facts about the class itself, for "will I get the recording?" and the like."""
        e, cfg = self.engine, self.engine.cfg
        steps = "; ".join(f"{t.title or 'Topic'}: {', '.join(c.title for c in t.concepts if c.title and not c.is_media_task)}" for t in e.plan.topics)
        facts = [f"Title of the class: {cfg.title or e.plan.slide_title}",
                 f"Teacher: {cfg.teacher_name}, an AI teacher (a computer program, not a person)"
                 + (". A person from the school leads this class and calls the AI teacher when needed" if e._led else ""),
                 "Nothing was prepared for this class: the person from the school teaches it live" if e.plan.total_concepts == 0
                 else f"The lesson, step by step: {steps}",
                 *([] if cfg.hosted else      # whether the meeting is recorded, and where that is found, is not known here
                   ["The class is recorded. After it ends, it can be watched again from the same class page" if cfg.recorded
                    else "The class is not recorded"]),
                 "Quick questions come up during the class. A right answer earns points, and a quicker one earns a little more. Each student "
                 f"sees their own points on their screen, and everyone sees the {'points (without names)' if e.names_hidden else 'first names'} of the top {cfg.leaderboard_top}"]
        if cfg.camera != "off":
            facts.append(("Every student needs their camera on in this class; one whose camera does not work can ask to be let in without it"
                          if cfg.camera == "required" else "A student's camera opens when they come in, and they may turn it off")
                         + ". The picture is seen by the student and by the people from the school who help in this class, never by other "
                           "students, and it is not kept")
        facts.append("A student who hears nothing: turn the sound up on the device; if that does not help, leave the class and come in "
                     "again (their points are kept)")
        return facts

    def now(self) -> str:
        """What is being taught this moment."""
        if self.unheard:
            return UNHEARD
        last = self.taught.last
        if last is None:
            return ""
        n = last.n if last.kind in (HEARD, SAID) else (self.taught.number_of(self.engine._at) or last.n)
        title = self.taught.title_of(n)
        return f"part {n}" + (f" ({title})" if title else "")

    def later(self) -> str:
        """The steps she is still to give, topic by topic. One that was passed
        over is not among them: nobody is told that it comes later."""
        e = self.engine
        if e._led:
            return UNKNOWN
        start, topics = e._goto or e._cursor, []
        for ti, topic in enumerate(e.plan.topics):
            names = [c.title for ci, c in enumerate(topic.concepts) if (ti, ci) >= start and c.title and not c.is_media_task
                     and self.taught.number_of((ti, ci)) is None]
            if names:
                topics.append(f"{topic.title or 'Topic'}: {', '.join(names)}")
        return "; ".join(topics)

    def notes(self) -> Dict[str, Any]:
        """A person who leads teaches the lesson in their own way: all of it
        is there to answer from, given or not (and what they taught still is
        once they gave her the rest)."""
        return {"about": self.about(), "lesson": self.taught.lesson(whole=self.engine._led), "taught": self.taught.parts(),
                "now": self.now(), "later": self.later()}

    # ── a question comes in ──────────────────────────────────────────────────

    async def take(self, m: Any, msg: Dict[str, Any], now: int, *, floor: bool = False) -> Optional[Doubt]:
        """One learner's question. `reply` in it = their screen can show an
        answer in writing; `ref` = its own name for this question, said back
        when it is taken; `about` = it was typed under a private message of
        theirs. `floor` = asked aloud by the one who had the floor: she
        answers that one at once, aloud."""
        e, reply = self.engine, msg.get("reply") is True
        name = msg["ref"] if isinstance(msg.get("ref"), str) and _REF.fullmatch(msg["ref"]) else None
        ref = {"ref": name} if name else {}
        before = e.doubts.find(self._got.get(m.identity, {}).get(name))
        if before is not None:             # their app did not hear that it arrived, and sent it again: that is no second one
            await self._tell_one(m.identity, before, reply, **ref)
            return before
        ai = self.mode if reply and self.able and not floor and self._takes else "off"
        if ai == "draft" and not any(x.present and x.assistant for x in e.members.values()):
            ai = "off"                     # nobody is there to send it
        private = not floor and self._goes_on(m.identity, msg.get("about"), now)
        add = e.doubts.add_private if private else partial(e.doubts.add, pinned=floor, ai=ai)
        d = add(m.identity, e.to_class(m), msg.get("text"), now_ms=now, spoken=floor or bool(msg.get("spoken")),
                topic_index=e.topic_i, reply=reply, place=self.place)
        if d is None:
            if reply:
                await e._send(m.identity, {"type": "doubt_refused", "reason": e.doubts.why_not(msg.get("text")), **ref})
            return None
        if name:
            self._got[m.identity] = dict([*self._got.get(m.identity, {}).items(), (name, d.id)][-REFS_KEPT:])
        if private:
            self._take_care(d, follows=any(x.care and x.by == d.by for x in e.doubts.all()))
        # Its author is told it arrived. The room sees it only once it has been looked at and found fit (`engine._check_doubts`).
        e._dirty = True
        await self._tell_one(m.identity, d, reply, **ref)
        if d.checked and d.open:           # the same as one already on the list: it counted as a vote
            await e._emit_doubts()
        self.kick()
        return d

    def _goes_on(self, identity: str, about: Any, now: int) -> bool:
        """Does what this learner types now belong to a private message of
        theirs? What is typed under one does, also when it is not known here
        (it was lost with the server that had it); and so does whatever comes
        soon after one, or after a person's reply."""
        if isinstance(about, str) and self.engine.doubts.find(about) is None:
            return True
        return any(d.id == about or (now - d.done_ms <= GOES_ON_MS and (not d.follows or d.answer_by == "staff"))
                   for d in self.engine.doubts.all() if d.care and d.by == identity)

    def got(self, identity: str) -> List[str]:
        """The last messages of this learner that were taken, by the names
        their app gave them: a screen that comes in anew knows from this
        which ones arrived, whatever became of them."""
        return list(self._got.get(identity, {}))

    # ── looking at questions ─────────────────────────────────────────────────

    def _start(self, coro: Coroutine[Any, Any, Any], among: set) -> None:
        task = asyncio.ensure_future(coro)
        among.add(task)

        def done(t: "asyncio.Future") -> None:
            among.discard(t)
            if t.cancelled():
                return
            if t.exception() is not None:
                logger.error("class %s: a question could not be dealt with", self.engine.cfg.class_id, exc_info=t.exception())
            if among is self._looks:
                self.kick()                # there is room for the next one
        task.add_done_callback(done)

    def kick(self) -> None:
        """Start looking at what waits, as far as there is room. (What may
        come from a learner in trouble waits for nothing: neither for a
        question to the class, nor for the teacher to be back after a move.)"""
        e = self.engine
        if self._closed:
            return
        for d in e.doubts.all():
            if d.worry and not d.care and d.checked is None and d.open and d.id not in self._worries:
                self._worries.add(d.id)
                self._start(self._worry(d), self._tasks)
        if self.quiet or e.between_servers:
            return
        if not self.able or e.room.now_ms() < self._failing_until:
            waiting = [d for d in e.doubts.all() if d.ai == "due"]
            for d in waiting:
                self._to_teacher(d, looked=False)
            if waiting:
                self._start(self._tell_all(waiting), self._tasks)
                e._look_at_doubts()
            return
        for d in e.doubts.due(AT_ONCE - len(self._looks)):
            d.ai = "now"
            self._start(self._look(d), self._looks)

    async def _look(self, d: Doubt) -> None:
        place, found = self.place, None
        try:
            found = await self._decide(d)
        except Exception:
            logger.exception("class %s: a question could not be looked at", self.engine.cfg.class_id)
        if self._closed:
            return                         # `end` has seen to it
        if d.care or d.removed or d.answered:
            d.ai = "done"                  # dealt with meanwhile, or it went with a private message of theirs
            return
        if found is None:
            d.ai_tries += 1
            if d.ai_tries < TRIES:
                d.ai = "due"
                return
            found = {"do": "teacher"}
        if found["do"] == "care":
            await self._settle(d, found, place)          # this helps nobody with a question to the class, and cannot wait
            return
        self._ready.append((d, found, place))
        await self.flush()

    async def _ask(self, coro: Coroutine[Any, Any, Any], seconds: float) -> Any:
        try:
            got = await asyncio.wait_for(coro, timeout=seconds)
        except Exception:
            logger.warning("class %s: the model could not be asked about a question", self.engine.cfg.class_id, exc_info=True)
            got = None
        self._failed = 0 if got is not None else self._failed + 1
        if self._failed >= FAILS_IN_A_ROW:
            self._failed, self._failing_until = 0, self.engine.room.now_ms() + FAILING_MS
        return got

    async def _decide(self, d: Doubt) -> Optional[Dict[str, Any]]:
        """What to do with it; None when nobody could look. An answer comes
        back from here only when a second look found it good."""
        e, notes = self.engine, self.notes()
        about = d if d.again else e.doubts.before(d)
        if about is not None and about is not d and e.room.now_ms() - about.done_ms > FOLLOWS_MS:
            about = None
        before = (about.text, about.answer) if about is not None else None
        got = await self._ask(e.brain.answer_covered(question=d.text, before=before, again=bool(d.again), notes=notes, lang=e.lang),
                              ANSWER_SECONDS)
        do, text_ = (got.get("do"), got.get("text")) if isinstance(got, dict) else (None, None)
        if do in ("care", "teacher"):
            return {"do": do}
        if do == "chat":
            return {"do": "teacher" if d.again else "chat"}
        if do != "answer" or not isinstance(text_, str) or not text_.strip():
            return None
        if private_detail(text_):
            return {"do": "teacher"}
        good = await self._ask(e.brain.check_written(question=d.text, before=before, answer=text_, notes=notes), CHECK_SECONDS)
        if good is None:
            return None
        return {"do": "answer", "text": text_, "part": self.taught.title_of(got.get("part"))} if good is True else {"do": "teacher"}

    async def _worry(self, d: Doubt) -> None:
        """It may come from a learner in trouble, and is looked at alone. The
        model says whether it does. When it cannot be asked, words that sound
        like it count; and a number or a link by itself is only kept back."""
        e, check = self.engine, getattr(self.engine.brain, "check_texts", None)
        got = await self._ask(check(texts=[care.masked(d.text)], kind="question", lesson_title=e.cfg.title or e.plan.slide_title,
                                    lang=e.lang), CHECK_SECONDS) if check is not None else None
        self._worries.discard(d.id)
        if self._closed or d.care or d.removed or d.answered:
            return
        ok = got[0] if isinstance(got, list) and len(got) == 1 else ("care" if care.sounds_like(d.text) else False)
        d.worry = ok == "care"
        if ok != "care" and not d.again and d.reply and self.able and self.mode != "off" and not private_detail(d.text):
            # Only a way of speaking: a question for her, like any other.
            d.ai, e._dirty = "due", True
            await self.tell(d)
        elif await self.judged(d, ok if ok == "care" or not private_detail(d.text) else False):
            await e._emit_doubts()
        self.kick()                        # what they typed besides has waited for this

    # ── what comes of it ─────────────────────────────────────────────────────

    async def flush(self) -> None:
        """Tell what was found out, and what an assistant wrote, unless a question is being put to the class."""
        while self._later and not self.quiet and not self._closed:
            doubt_id = next(iter(self._later))
            d, had = self.engine.doubts.find(doubt_id), self._later.pop(doubt_id)
            if d is not None:
                await self.tell(d, had=had)
        while self._ready and not self.quiet and not self._closed:
            await self._settle(*self._ready.pop(0))

    async def _settle(self, d: Doubt, found: Dict[str, Any], place: int) -> None:
        e, do = self.engine, found["do"]
        if d.care or d.removed or d.answered:
            d.ai = "done"                  # the same, while it waited to be told
            return
        d.place, d.done_ms = place, e.room.now_ms()
        if do == "care":
            await self.care(d)
            return
        if do == "answer" and self.mode == "auto":
            d.ai, d.answered = "done", True
            d.answer, d.answer_by, d.answer_name, d.part = found["text"], "ai", "", found["part"]
        elif do == "chat" and self.mode != "off":
            d.ai = "done"
            e.doubts.mark_chat(d)
        else:
            if do == "answer" and self.mode == "draft":
                d.draft, d.draft_part = found["text"], found["part"]
            self._to_teacher(d)
        e._dirty = True
        await self.tell(d)
        if d.open:
            e._look_at_doubts()

    async def judged(self, d: Doubt, ok: Any) -> bool:
        """A question was looked at for the room's list: True = fit for it,
        "care" = it comes from a learner in trouble, anything else = held
        back. Returns whether the list has changed."""
        e, listed = self.engine, bool(d.checked) and d.open
        e._dirty = True
        if ok == "care":
            await self.care(d)
            return listed
        d.checked = ok is True and not d.again      # (between its author and a person by now: never on the list)
        stands = e.doubts.fold(d) if d.checked else d
        if stands is d:
            await self.tell(d)
        else:                              # it stood on the list already: from here that one is theirs
            await self._tell_one(d.by, stands, True, was=d.id)
        return d.checked

    @staticmethod
    def _to_teacher(d: Doubt, *, looked: bool = True) -> None:
        """From here it goes the way of any question. One about an answer
        written to this learner alone is a person's, and never on the list.
        `looked` = the model had its look: the same words, asked at the same
        place, need no second one."""
        d.ai = "done" if looked else ""
        if d.again:
            d.again, d.checked = 2, False

    async def care(self, d: Doubt) -> None:
        await self._tell_all(self._take_care(d))

    def _take_care(self, d: Doubt, *, follows: bool = False) -> List[Doubt]:
        """For a person, first on their list, and the school's people are
        told. Never for the room, and never for her. Returns all that became
        private (see `DoubtBoard.private`)."""
        e, m = self.engine, self.engine.members.get(d.by)
        took = e.doubts.private(d, now_ms=e.room.now_ms(), follows=follows)
        for x in took if m is not None else ():
            x.full_name = m.name
        e.save_soon()                      # who is told and cannot come into the class reads it in the report
        self._alert()
        return took

    def _alert(self) -> None:
        """Tell the school's people that there is a private message: once for
        all there are (they read them in the class, or in its report), and
        again when that could not be done. Once the class is over there is no
        later beat to do it on: then at once."""
        e, now = self.engine, self.engine.room.now_ms()
        if e.on_care is None or self._alerting or (now < self._alert_after and not self._closed):
            return
        private = [d for d in e.doubts.all() if d.care]
        for d in private:
            told = max(x.alerted_ms for x in private if x.by == d.by)
            if not d.alerted_ms and told and now - told <= ALERT_COVERS_MS:
                d.alerted_ms = told        # they know of this learner. (Counted from when they were told: it does not go on for ever.)
        if all(d.alerted_ms for d in private):
            return
        self._alerting = True
        try:
            e.on_care().add_done_callback(self._alerted)
        except Exception:
            logger.exception("class %s: the school's people could not be told of a private message", e.cfg.class_id)
            self._alerted(None)

    def _alerted(self, task: Optional["asyncio.Future"]) -> None:
        e, now = self.engine, self.engine.room.now_ms()
        self._alerting, self._alert_after = False, now + ALERT_EVERY_MS
        if task is None or task.cancelled() or task.exception() is not None or not task.result():
            return
        for d in e.doubts.all():
            if d.care and not d.alerted_ms:
                d.alerted_ms = now
        e.save_soon()

    # ── telling the learners ─────────────────────────────────────────────────

    def _as_told(self, d: Doubt) -> Doubt:
        """The question as its learners have it."""
        return self._later.get(d.id, d)

    def record(self, d: Doubt, identity: str) -> Dict[str, Any]:
        """A question as one learner's own screen has it. What a learner in
        trouble wrote is not said back: somebody may be looking over their
        shoulder. And what follows "still not clear" is for its author alone:
        the others who asked it keep the answer they have."""
        d = self._as_told(d)
        staff = d.answered and d.answer_by == "staff"
        if d.care:
            return {"id": d.id, "text": "", "state": "care", "say": care.SENT if d.follows else care.REPLY,
                    "answer": d.answer if staff else None,
                    "by": "staff" if staff else None, "name": d.answer_name or None}
        if d.again and identity != d.by:
            return {"id": d.id, "text": d.text, "state": "answered", **d.others, "mine": identity in d.same, "more": False}
        state = "waiting" if d.with_ai and self.mode != "auto" else d.state
        return {"id": d.id, "text": d.text, "state": state, "answer": (d.answer or None) if d.answered or d.again else None,
                "by": (d.answer_by or None) if d.answered else None, "name": (d.answer_name or None) if staff else None,
                "part": (d.part or None) if d.answered else None, "corrected": d.corrected and d.answered,
                "mine": identity == d.by or identity in d.same,
                # "still not clear" can be said of it
                "more": identity == d.by and d.answered and d.written and not self._closed}

    async def _tell_one(self, identity: str, d: Doubt, shows: bool, **more: Any) -> None:
        await self.engine._send(identity, {"type": "my_doubt", **self.record(d, identity), **more} if shows
                                else {"type": "doubt_ack", "id": d.id, "state": plain(d)})

    async def tell(self, d: Doubt, *, had: Optional[Doubt] = None) -> None:
        """Whoever asked this very question is told how it stands; and its
        answer in writing goes to everyone who wanted it too. After "still
        not clear" the others have theirs, unless it is a new one: `had` =
        the question as they have it, from before a question to the class.
        Meanwhile one assistant may have written to all of them, and then one
        to its author alone."""
        d = self._as_told(d)
        await self._tell_one(d.by, d, d.reply)
        wanted = d.same | d.able if d.answered and d.written else d.same
        new = had is not None and bool(d.again) and d.others.get("answer") != (had.others if had.again else self._as_it_stands(had)).get("answer")
        for who in sorted(wanted - {d.by}) if new or not (d.care or d.again) else ():
            await self._tell_one(who, d, True)

    async def _tell_all(self, doubts: List[Doubt], had: Optional[Dict[str, Doubt]] = None) -> None:
        for d in doubts:
            await self.tell(d, had=(had or {}).get(d.id))

    def mine(self, identity: str) -> List[Dict[str, Any]]:
        """This learner's questions and what became of them, for a screen
        that comes in anew. A private message is there until they put it
        away: a person may have written back while they were gone."""
        now, private, out = self.engine.room.now_ms(), [], []
        for d in map(self._as_told, self.engine.doubts.all()):
            if d.care:
                if identity == d.by and not d.closed:
                    old = now - d.done_ms > (CARE_REPLY_SHOWN_MS if d.answered else CARE_SHOWN_MS)
                    private.append((d.answered, {**self.record(d, identity), **({"folded": True} if old else {})}))
            elif not d.chat and (identity == d.by or identity in d.same
                                 or (identity in d.able and ((d.answered and d.written) or bool(d.again)))):
                out.append(self.record(d, identity))
        private.sort(key=lambda p: p[0])   # were there too many, the ones a person has replied to stay
        return [row for _, row in private[-SHOWN_PRIVATE:]] + out[-SHOWN_MINE:]

    def put_away(self, identity: str, doubt_id: Any, answered: bool) -> None:
        """A learner puts a private message away. (`answered` = their screen
        had a person's reply; one that was on its way just then is still
        shown.)"""
        d = self.engine.doubts.find(doubt_id)
        if d is not None and d.care and d.by == identity and (answered or not d.answered):
            d.closed, self.engine._dirty = True, True

    async def again(self, identity: str, doubt_id: Any) -> None:
        """"Still not clear." The first time, about an answer of hers, she
        explains it once more; from then on it is a person's."""
        d = self.engine.doubts.find(doubt_id)
        if d is None or d.by != identity or not d.reply or d.removed or d.care or not (d.answered and d.written) or self._closed:
            return
        if d.id in self._later:
            return                         # a person has just written about it: that is on its way
        if not d.again:
            d.others = self._as_it_stands(d)
        d.answered, d.passed = False, False
        if d.answer_by == "ai" and not d.again and self.mode == "auto" and self.able:
            d.again, d.ai, d.ai_tries = 1, "due", 0
        else:
            d.again = 2
            self._to_teacher(d)
        self.engine._dirty = True
        await self.tell(d)
        self.kick()

    # ── the assistant ────────────────────────────────────────────────────────

    @property
    def _takes(self) -> bool:
        """Something can still be written to a learner. Also while the class
        moves to another server: it goes out, and into the last save."""
        return not self._closed or self.engine._suspended

    @staticmethod
    def readers(d: Doubt) -> List[str]:
        """Who gets what an assistant writes about it: whoever asked it, and
        those who voted for it, if their screen can show it. Nobody when its
        author's cannot: it would count as answered, and they would never
        hear the answer."""
        return [d.by, *([] if d.care or d.again else sorted((d.able | d.same) - {d.by}))] if d.reply else []

    @staticmethod
    def _as_it_stands(d: Doubt) -> Dict[str, Any]:
        """The answer that the others who asked it keep, when what follows is for its author alone."""
        return {"answer": d.answer or None, "by": d.answer_by or None, "name": (d.answer_name or None) if d.answer_by == "staff" else None,
                "part": d.part or None, "corrected": d.corrected}

    @staticmethod
    def _others(d: Doubt) -> int:
        """After "still not clear": how many others asked it too, and keep the first answer."""
        return len((d.able | d.same) - {d.by}) if d.again else 0

    def _left(self, d: Doubt) -> bool:
        """Whoever sent this private message is not in the class now: a reply reaches them when they come back."""
        m = self.engine.members.get(d.by)
        return d.care and not (m is not None and m.present)

    def more(self, d: Doubt) -> Dict[str, Any]:
        """What the assistants' list says of a question beside its text (only what applies)."""
        to = len(self.readers(d))
        said = {"care": d.care, "left": self._left(d), "again": d.again == 2, "before": d.answer if d.again == 2 else "",
                "others": self._others(d), "draft": d.draft if to else "", "part": d.draft_part if to and d.draft else "", "to": to,
                "was": self.engine.doubts.was(d)}
        return {k: v for k, v in said.items() if v}

    def taken(self) -> List[Dict[str, Any]]:
        """Private messages that somebody has seen to: who did, what they
        wrote back, and still who it is from. The one seen to last comes
        first: whoever has just written finds it there."""
        done = sorted((d for d in self.engine.doubts.all() if d.care and not d.open and not d.removed), key=lambda d: d.taken_ms or d.done_ms)
        return [{"id": d.id, "text": d.text, "by": d.who, "taken_by": d.care_by, "answer": d.answer,
                 "name": d.answer_name, "to": len(self.readers(d)), **({"left": True} if self._left(d) else {})}
                for d in done[:-SHOWN_TAKEN - 1:-1]]

    async def _write(self, d: Doubt, text_: str, name: str, part: str = "", *, everyone: bool = False, alone: bool = False) -> None:
        if self.quiet and not d.care:      # it may be the very answer to the question that is open
            self._later.setdefault(d.id, replace(d))
        if everyone and d.again:
            # Put right for all who asked it, and not only for the one to whom it was still not clear.
            d.corrected = d.corrected or (d.others.get("by") == "ai" and text_ != d.others.get("answer"))
            d.again, d.others = 0, {}
        elif alone and not d.again and not d.care:
            # Written to the one to whom it was still not clear, while somebody answered all who asked it. It may be
            # personal: the others never see it, and keep that answer. (None, where it was lost with a server.)
            d.again, d.others = 2, self._as_it_stands(d)
        d.corrected = d.corrected or (d.answered and d.answer_by == "ai" and text_ != d.answer)
        d.answered, d.answer, d.answer_by, d.answer_name, d.part = True, text_, "staff", name, part
        d.done_ms, d.ai, d.draft, d.draft_part = self.engine.room.now_ms(), "done", "", ""
        if d.care:
            d.care_by, d.closed, d.taken_ms = d.care_by or name, False, d.done_ms
        if d.id not in self._later:
            await self.tell(d)

    async def reply(self, by: Optional[str], data: Dict[str, Any]) -> None:
        """An assistant writes to whoever asked: an answer of their own, the
        one she prepared, or the right one in place of hers. `all` = to
        everyone who asked it, however many there are by now; `one` = to its
        author alone. Neither = their screen knew of one learner only, and
        may be behind. What is written to one learner may be personal: it
        goes to nobody else, and comes back when others have asked it too."""
        e = self.engine
        d, text_ = e.doubts.find(data.get("doubt_id")), typed.one_line(data.get("text"))[:REPLY_MAX_CHARS].strip()
        m = e.members.get(by) if by else None
        if m is None or not self._takes:
            return
        refused = {"type": "control_refused", "action": "reply_doubt", "doubt_id": data.get("doubt_id")}
        itself = d is not None and d.id == data.get("doubt_id")      # else it has joined another one, which has another author
        if d is None or d.removed or d.chat or not text_ or not self.readers(d) or (d.care and not itself):
            await e._send(m.identity, {**refused, "reason": "no_text" if d is not None and not text_ else "no_reply"})
            return
        everyone, alone = data.get("all") is True, data.get("one") is True
        asked = len({d.by} | d.able | d.same)
        if asked > 1 and not everyone and not (itself and (alone or d.care or d.again)):
            await e._send_desks()
            await e._send(m.identity, {**refused, "reason": "more", "to": asked})
            return
        listed = bool(d.checked) and d.open
        await self._write(d, text_, m.name, d.draft_part if text_ == d.draft else "", everyone=everyone, alone=alone)
        await self._changed(listed)

    async def send_drafts(self, by: Optional[str], ids: Any) -> None:
        """The answers she prepared, as they are: the ones the assistant has
        before them (`ids`), and no other. A person looks first."""
        m = self.engine.members.get(by) if by else None
        if m is None or not self._takes or not isinstance(ids, list):
            return
        ready = [d for d in self.engine.doubts.all() if d.id in ids and d.open and d.draft and not d.care and self.readers(d)]
        listed = any(d.checked for d in ready)
        for d in ready:
            if d.open:                     # another assistant may be at it too
                await self._write(d, d.draft, m.name, d.draft_part)
        if ready:
            await self._changed(listed)

    async def _changed(self, listed: bool) -> None:
        self.engine._dirty = True
        if listed:
            await self.engine._emit_doubts()
        await self.engine._send_desks()

    async def take_care(self, by: Optional[str], doubt_id: Any) -> None:
        """An assistant says they are taking care of a learner's private message."""
        d, m = self.engine.doubts.find(doubt_id), self.engine.members.get(by) if by else None
        if d is not None and m is not None and d.care and not d.care_by:
            d.care_by, d.taken_ms = m.name, self.engine.room.now_ms()
            await self._changed(False)

    async def switch(self, mode: Any) -> None:
        e = self.engine
        if mode not in MODES or mode == self.mode or self._closed:
            return
        self.mode = mode
        if mode == "off":
            left = [d for d in e.doubts.all() if d.ai == "due"]
            for d in left:
                self._to_teacher(d, looked=False)
            await self._tell_all(left)
            e._look_at_doubts()
        await e._emit(e._control_event())
        await self._changed(False)
        self.kick()

    def public(self) -> Dict[str, Any]:
        """For the assistants: what was dealt with in writing, the newest first."""
        every, was = self.engine.doubts.all(), self.engine.doubts.was
        done = sorted((d for d in every if d.answered and d.written and not d.care), key=lambda d: -d.done_ms)
        chat = [d for d in every if d.chat]
        return {"type": "answers", "mode": self.mode if self.able else "off", "able": self.able,
                "n": len(done), "drafts": sum(1 for d in every if d.open and d.draft and self.readers(d)),
                # a person teaches, and she has no words of theirs to answer from
                "unheard": self.mode != "off" and self.able and not self._closed and self.unheard,
                # `waits`: they get it when the question to the class is over; `was`: as in `more`
                "items": [{"id": d.id, "text": d.text, "by": self.engine.asker(d), "to": len(self.readers(d)), "answer": d.answer, "who": d.answer_by,
                           "name": d.answer_name or None, "part": d.part or None, "corrected": d.corrected,
                           **({"others": self._others(d)} if self._others(d) else {}), **({"was": was(d)} if was(d) else {}),
                           **({"waits": True} if d.id in self._later else {})} for d in done[:SHOWN_ANSWERED]],
                "chat": {"n": len(chat), "items": [{"id": d.id, "text": d.text, "by": self.engine.asker(d)} for d in chat[:-SHOWN_CHAT - 1:-1]]}}

    # ── the class goes on ────────────────────────────────────────────────────

    def over(self, *, prompt: str = "", options: Any = (), right: Optional[str] = None) -> None:
        """A question to the class is over, and its answer is on every screen."""
        self.note("asked", prompt=prompt, options=options, right=right)
        self._start(self.pulse(), self._tasks)

    async def pulse(self) -> None:
        if self._closed:
            return
        await self.engine._show_doubts_held()
        await self.flush()
        self.kick()
        self._alert()

    async def settled(self, seconds: float) -> None:
        """Before the class's last round of questions: wait a little for the ones that are with the model."""
        e = self.engine
        until = e.room.now_ms() + int(seconds * 1000)
        while any(d.with_ai for d in e.doubts.all()) and not self._closed and not e._stop and e.room.now_ms() < until:
            await e.room.sleep(0.25)

    def end(self, *, moving: bool = False) -> None:
        """The class is over: whatever is still with the model is a person's,
        and what an assistant wrote goes out. `moving` = another server
        carries the class on, and looks at it anew."""
        if not self._closed:
            self._closed = True
            for task in [*self._looks, *self._tasks]:
                task.cancel()
            self._ready.clear()
        later, self._later = self._later, {}
        if moving:
            return
        every = self.engine.doubts.all()
        for d in every:
            if d.with_ai:
                self._to_teacher(d)
        tell = [d for d in every if d.id in later]
        for d in self.engine.doubts.unsettled():
            if not d.care:                 # else it went with the one before it
                tell += self._take_care(d)
        if tell:
            self._start(self._tell_all(tell, later), self._tasks)
        self._alert()                      # of one that was waiting its turn

    async def last_look(self) -> None:
        """The class is over (`end` came before this). What is still to be
        told goes out first. What came in at the very end was seen by nobody,
        and it may be from a learner in trouble: one quick look, for that."""
        e, check = self.engine, getattr(self.engine.brain, "check_texts", None)
        if self._tasks:
            await asyncio.wait(list(self._tasks), timeout=LAST_LOOK_SECONDS)
        if e._doubt_check is not None and not e._doubt_check.done():
            e._doubt_check.cancel()        # one look at each: this one
            await asyncio.wait([e._doubt_check])
        rows = [d for d in e.doubts.all() if d.checked is None and d.open][:LAST_LOOK_ROWS] if check is not None else []
        parts = [rows[i:i + LAST_LOOK_BATCH] for i in range(0, len(rows), LAST_LOOK_BATCH)]
        got = await asyncio.gather(*(self._ask(check(texts=[care.masked(d.text) for d in part], kind="question",
                                                     lesson_title=e.cfg.title or e.plan.slide_title, lang=e.lang), LAST_LOOK_SECONDS)
                                     for part in parts))
        for part, verdicts in zip(parts, got):
            for d, ok in zip(part, verdicts if isinstance(verdicts, list) and len(verdicts) == len(part) else ()):
                if d.care:
                    continue               # it went with the one before it
                if ok == "care":
                    await self.care(d)
                else:
                    d.checked = ok is True and not private_detail(d.text)
        for d in e.doubts.unsettled():     # typed in these very last seconds
            if not d.care:
                await self.care(d)

    # ── the class's checkpoint ───────────────────────────────────────────────

    def dump(self) -> Dict[str, Any]:
        return {"mode": self.mode, "set": self.engine.cfg.answers, "got": {who: dict(refs) for who, refs in self._got.items()},
                "taught": self.taught.dump()}

    def restore(self, state: Any, *, same_plan: bool) -> None:
        if not isinstance(state, dict):
            return
        # What an assistant switched to stands, unless the class was set up anew since (while people waited for it to begin).
        chosen = self.engine.cfg.answers
        if state.get("mode") in MODES and state.get("set", chosen) == chosen:
            self.mode = state["mode"]
        if isinstance(state.get("got"), dict):
            self._got = {str(who): {ref: d for ref, d in refs.items() if isinstance(d, str)}
                         for who, refs in state["got"].items() if isinstance(refs, dict)}
        if same_plan:
            self.note("restore", state.get("taught"))


def _may_be_private(d: Dict[str, Any]) -> bool:
    """A private message, or one that may be: a server from before there
    were any keeps no `care` with a question (see `DoubtBoard.kept`)."""
    if d.get("care"):
        return True
    if d.get("held"):
        return "care" not in d             # the class never saw it: "answered" says only that an assistant saw to it
    # Nobody had looked at it when an assistant did away with it, or the class was over.
    unseen = d.get("waiting") and not d.get("answer")
    return bool(unseen or ("care" not in d and not d.get("answered"))) and care.sounds_like(d.get("text"))


def asked_by(rows: List[Dict[str, Any]], identity: str) -> List[Dict[str, Any]]:
    """What one learner asked and what became of it, out of the class's
    stored questions (`engine._finish`), for their own report. A private
    message is not in it: somebody else may read it with them. And what
    followed "still not clear" is in its author's only."""
    out = []
    for d in rows:
        if not isinstance(d, dict) or d.get("chat"):
            continue
        if d.get("by") != identity and identity not in (d.get("same") or []):
            continue
        if _may_be_private(d):           # after whose it is: reading the words takes time, and the class ends for everybody at once
            continue
        said = {"answered": bool(d.get("answered")), "answer": d.get("answer") or None, "by": d.get("answer_by") or None,
                "name": d.get("answer_name") or None, "part": d.get("part") or None}
        if d.get("again") and d.get("by") != identity:
            others = d["others"] if isinstance(d.get("others"), dict) else {}
            said = {"answered": True, **{k: others.get(k) for k in ("answer", "by", "name", "part")}}
        out.append({"text": d.get("text") or "", **said})
    return out


__all__ = ["ClassAnswers", "MODES", "REPLY_MAX_CHARS", "asked_by", "plain"]
