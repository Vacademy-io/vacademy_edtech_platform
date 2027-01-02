"""The class conductor: walks one compiled lesson once, for the whole room.

    lobby -> welcome
      for each topic:
        for each concept:  (guess) -> board + narration -> timed quiz -> reveal
        recap -> leaderboard -> doubts
    podium + each learner's own report

What is the same for everyone (board, captions, the question, the tally, the
leaderboard) is broadcast once. What is personal (your result, your hint,
your rank, your report) is sent privately. The model is asked once per class
moment (mark a batch of open answers, answer the top doubts), never once per
learner, so the cost of a class does not grow with its size.

Learners never see each other: a classmate is a first name and a score.
"""
from __future__ import annotations

import asyncio
import logging
import time
from collections import Counter
from dataclasses import dataclass, field
from typing import Any, Dict, List, Optional, Tuple

from ..runtime import state as sm
from ..runtime.speech import NAME_TOKEN, tutor_segments
from . import doubts as doubts_mod
from . import lines, rounds, scoring
from .answers import ClassAnswers, asked_by, plain
from .doubts import Doubt, DoubtBoard
from .ports import BrainPort, RoomPort, StorePort, VoiceDown
from .scoring import Scoreboard, first_name
from .watch import ClassWatch, activeness

logger = logging.getLogger(__name__)

# Phases a learner's screen can be in.
LOBBY, TEACHING, QUIZ, REVEAL, RECAP, DOUBTS, ENDED = "lobby", "teaching", "quiz", "reveal", "recap", "doubts", "ended"

TICK_SECONDS = 0.25
PROGRESS_EVERY_MS = 1000
PULSE_SECONDS = 2.0
BRAIN_TIMEOUT_SECONDS = 12.0
OPEN_GRADE_BATCH = 50
# Doubts wait to be looked at before the room sees them: a batch at a time,
# not more often than this, and not for longer than this per try.
DOUBT_CHECK_EVERY_MS = 4000
DOUBT_CHECK_BATCH = 25
CHECK_TIMEOUT_SECONDS = 6.0
# Before the last round of questions of the class: this long for the ones that are with the model.
LAST_LOOKS_SECONDS = 8.0
# With nobody in the room for this long, what costs money while it is on
# (the face) is put down until someone is back.
REST_AFTER_EMPTY_MS = 60_000
# The ending could not be stored: tried again after these waits (about three
# minutes in all) while this server keeps the class. Short waits: the sooner
# it is stored once the database is back, the less chance another server has
# to take a class that is in fact over.
SAVE_FINAL_RETRY_SECONDS = (1.0,) * 5 + (2.0,) * 25 + (5.0,) * 25
# A learner may send this many messages in the window before being ignored
# for the rest of it (a stuck button must not flood the room).
RATE_WINDOW_MS = 5000
RATE_MAX = 12
# The names of who is here go to every screen: when they change, and no oftener than this.
NAMES_EVERY_MS = 5_000
NAMES_SHOWN = 300
# Questions an assistant asks on the spot: this many may wait their turn, and
# each is this long and has this many options at most.
ASKED_NOW_MAX_WAITING = 3
SILENT_REVEAL_SECONDS = 9.0
ASKED_NOW_PROMPT_CHARS = 300
ASKED_NOW_OPTION_CHARS = 120
ASKED_NOW_OPTIONS = 6
ASKED_NOW_SECONDS = (5, 120)
# What an assistant's desk shows of the room: this many doubts and raised hands.
DESK_DOUBTS = 20
DESK_HANDS = 20
DESK_TOPICS = 40
OUTLINE_STEPS = 200                    # steps on the assistant's list of the lesson, over all its topics
CALLS = ("step", "topic", "quiz", "questions", "rest")   # what a person who leads the class can call the AI teacher for
GUEST_WAIT_MS = 30_000                 # a learner asked to speak has this long to turn their microphone on
# Suggestions for the person teaching, from what they say: looked for when they have said this much
# since the last time, not more often than this, and this many times in one class at most.
SUGGEST_WORDS = 40
SUGGEST_EVERY_MS = 45_000
SUGGEST_MOST_TIMES = 120
SUGGEST_KEPT = 3                       # on their screen at a time, the newest first
SUGGEST_BEFORE = 12                    # earlier ones the model is told not to repeat
HEARD_PIECE_CHARS = 1000
HEARD_KEPT_CHARS = 3000
ROSTER_PEOPLE = 300                    # names on the assistant's list of who came
# "hello" asks for the class as it stands (a whole snapshot): one seat is
# answered at most this often, however often it asks.
HELLO_EVERY_MS = 1000
# A message is timed from when it reached this server, not from when its
# turn came; a stamp older than this is not believed.
ARRIVAL_MAX_AGE_MS = 30_000
REACTIONS = ("👍", "👏", "❤️", "😮", "🤔", "😂")
# What a learner sends that shows they are taking part.
ACTS = ("answer", "doubt", "doubt_again", "upvote", "hand", "guest_mic", "floor_say", "reaction")
HIGHLIGHT_MAX_CHARS = 120
# With unsaved changes (a new doubt, someone joining) the class is saved at
# most this often; it is always saved when the lesson moves on a step.
CHECKPOINT_EVERY_MS = 15_000
# A conductor that takes a class over numbers its events well past anything
# the one before it can have sent after its last save.
SEQ_JUMP = 100_000


@dataclass
class ClassConfig:
    class_id: str
    title: str = ""
    teacher_name: str = "your teacher"
    language: str = "en"             # the language spoken in this class
    course_language: str = "en"      # the language the plan was compiled in
    lobby_seconds: float = 0.0
    # Seconds a question stays open, by kind; missing = rounds.DEFAULT_SECONDS.
    quiz_seconds: Dict[str, int] = field(default_factory=dict)
    reveal_pause_seconds: float = 4.0
    leaderboard_top: int = 5
    # Below this percent right, the teacher goes over the point once more.
    reteach_below: int = 50
    guesses: bool = True             # ask the compiled "predict" question as a quick guess
    doubts_per_break: int = 3
    floor_wait_seconds: float = 25.0
    max_minutes: Optional[int] = None
    # When the class is due to start (server ms). The lobby lasts until then,
    # or for lobby_seconds, whichever is later.
    starts_at_ms: Optional[int] = None
    # After the bell, how long to wait for the first person before giving up.
    wait_for_people_seconds: float = 600.0
    # With nobody in the room the teacher stops (an empty room is not taught,
    # and not billed); after this long with nobody, the class ends. 0 = never.
    empty_end_seconds: float = 180.0
    # With people already waiting, the face is brought up this long before the
    # bell (it takes a few seconds to appear), so the teacher begins on the bell.
    face_lead_seconds: float = 10.0
    # Until this time (server ms) the doors are open and the rest of the batch
    # may still come: a class that has begun does not end for being empty
    # before it. None = no such time is known.
    doors_close_ms: Optional[int] = None
    # A pause nobody ends is lifted after this long. 0 = never.
    pause_max_seconds: float = 600.0
    # After the bell, how long the class waits for an assistant to press
    # "start" before it begins by itself. 0 = it begins on the bell.
    start_wait_seconds: float = 0.0
    # An assistant who is speaking to the class and leaves the room: the
    # lesson goes on after this long.
    speaker_gone_seconds: float = 20.0
    # While an assistant speaks, the face stays up this long, then is put
    # down until the lesson goes on (it costs money only while it is on).
    speaker_rest_seconds: float = 45.0
    # A person leads this class: the AI teacher says nothing until she is
    # called for one thing, and is quiet again when it is done. If nobody
    # starts the class in `start_wait_seconds`, she gives it herself.
    led: bool = False
    # A class a person leads may run this long, whatever `max_minutes` says.
    led_max_minutes: int = 180
    # The class is given inside a meeting (Vacademy Meet): people speak, show themselves and share their screens
    # there. One a person leads there begins when they and a learner are here, and is never given without them.
    hosted: bool = False
    # While a person leads: with nobody there who runs the class for this long, it ends. 0 = never.
    leader_gone_seconds: float = 600.0
    # ... or, in a class that is the AI teacher's own (somebody took the lead and is gone), she goes on with it.
    leader_gone_takes_back: bool = False
    # Whoever set the meeting up keeps learners' names from the class, or also from the people who run it: "Learner 3"
    # is shown and said in their place.
    hide_from_class: bool = False
    hide_from_staff: bool = False
    # Called after a silence, her face was just brought back: this long for
    # every screen to show it, before her first words.
    call_settle_seconds: float = 3.0
    # The learners' own cameras: off (theirs to show themselves, nobody is told)
    # | on (open unless they turn it off) | required (needed to come in). Unless
    # it is off, the class's assistants may see them (see `watch.py`).
    camera: str = "off"
    # Learners are shown the names of who is here (never a picture).
    show_names: bool = False
    # Learners' questions answered in writing by the AI teacher (see `answers.py`): off | draft | auto.
    answers: str = "off"
    recorded: bool = False           # the class can be watched again afterwards (she is asked about it)


@dataclass
class Member:
    identity: str
    name: str
    present: bool = True
    staff: bool = False
    # Staff who run this class with the AI teacher: they may start, pause and
    # end it, speak to the room, and ask a question on the spot.
    assistant: bool = False
    joined_ms: int = 0
    n: int = 0                       # the how-manieth learner to come (staff: 0), for where their name is not shown
    seen_ms: int = 0                 # total time present, for attendance
    camera: Optional[bool] = None    # their own camera is open, as their device says; None = not said
    asks_in: bool = False            # has no camera, and asks to be let in without one
    excused: bool = False            # may be here without a camera
    # How active they are is told from these (see `watch.activeness`).
    acted_ms: int = 0                # the last time they did something in the class
    missed: int = 0                  # questions in a row they left unanswered since
    screen: Optional[bool] = None    # the class is on their screen, as their device says; None = not said
    screen_ms: int = 0               # ... since then
    face: Optional[bool] = None      # somebody sits at their camera, as their device says
    face_ms: int = 0
    _since_ms: int = 0


class ClassEngine:
    def __init__(self, plan: sm.LessonPlan, cfg: ClassConfig, room: RoomPort, *, brain: Optional[BrainPort] = None,
                 store: Optional[StorePort] = None, resume: Optional[Dict[str, Any]] = None) -> None:
        """`resume` = the last checkpoint of this class, when another server
        was running it and stopped: the class carries on from that step."""
        self.plan, self.cfg, self.room, self.brain, self.store = plan, cfg, room, brain, store
        self.phase = LOBBY
        self.scores = Scoreboard()
        self.doubts = DoubtBoard()
        self.members: Dict[str, Member] = {}
        self.round: Optional[rounds.QuizRound] = None
        self.last_reveal: Optional[Dict[str, Any]] = None
        self.hands: List[str] = []
        self.topic_i = 0
        self.done = 0
        self.questions = 0                 # the lesson's questions asked: the number learners see ("Question 3")
        self.marked = 0                    # questions marked right or wrong, those asked on the spot too: what a result is out of
        self.started_ms: Optional[int] = None
        self.ended = False
        self._stop = False
        self._paused = False
        self._holds: set = set()           # reasons the lesson is held back, other than a staff pause
        self._board_topic_id: Optional[str] = None
        self._board_ops: List[Dict[str, Any]] = []
        self._caption: Optional[str] = None
        self._floor: Optional[str] = None
        self._floor_text: Optional[str] = None
        self._reactions: Counter = Counter()
        self._rate: Dict[str, List[int]] = {}
        self._hello_at: Dict[str, int] = {}
        self._mcq_index: Dict[str, Optional[int]] = {}
        self._pulse_task: Optional[asyncio.Task] = None
        self._doubt_check: Optional["asyncio.Future"] = None
        self._doubt_checked_ms = 0
        self._paused_at: Optional[int] = None
        self._standing = False             # stopped between two steps because staff paused the class
        self._resting = False              # the face was put down for an empty room
        # Asked just before the teacher's first words: when the bell has rung
        # and someone is here, and when a class is carried on from another
        # server. Whoever runs the class may end it there (it was cancelled),
        # move the bell (it was rescheduled) or step down (the class is no
        # longer this server's). Optional: an async callable.
        self.before_teaching: Optional[Any] = None
        # A learner's message says they may be in trouble: called to tell the people who run the class, wherever
        # they are (once for all such messages there are). Optional: a plain callable that starts it and returns
        # the task: true once they were told (else it is called again later).
        self.on_care: Optional[Any] = None
        self.final_saved = False           # the ending is stored: nothing is left to carry on
        self._ending: Optional[str] = None  # why the class is ending, once it is
        self._ending_summary: Optional[Dict[str, Any]] = None
        self.carried_ending = False        # this server is finishing an ending another could not store
        self._warm_task: Optional["asyncio.Future"] = None
        self._people_sent = -1
        # The next step of the lesson: (topic, concept). concept == number of
        # concepts in the topic means "the topic's recap and doubts".
        self._cursor: Tuple[int, int] = (0, 0)
        self._seq = 0
        self._dirty = False
        self._last_save_ms = 0
        self._suspended = False
        self._resumed = False
        self._coming_back = False          # carried on from another server, not teaching again yet
        self._answers_resolved = False
        self._reason: Optional[str] = None
        self._empty_since: Optional[int] = None
        self._deserted_since: Optional[int] = None   # ... and since when nobody at all is there, staff neither
        self._solo = False                 # whoever runs the class had her go on without a learner there
        self._starts_at_ms: Optional[int] = cfg.starts_at_ms
        # ── the assistant (a person who runs the class with the AI teacher) ──
        self._start_now = False            # an assistant pressed "start"
        self._waiting = False              # the bell has rung; waiting for an assistant to start
        self._speaker: Optional[str] = None  # the assistant speaking to the class right now
        self._speaker_camera = False       # ... and showing their camera
        self._speaker_gone_ms: Optional[int] = None
        self._live_since_ms: Optional[int] = None
        self._live_ms = 0                  # total time a person spoke to the class in the AI teacher's place
        self._covered: set = set()         # (topic, step) taken by the AI teacher, for the class's summary
        self._cuts = 0                     # times the teacher's voice was cut off for the assistant
        # The learner the assistant has given a turn to speak aloud to the class (while the assistant is live).
        self._guest: Optional[str] = None
        self._guest_on = False             # their microphone is on
        self._guest_since_ms = 0
        self._voice_lock = asyncio.Lock()  # microphones are opened and closed one after the other
        self._voice_tasks: set = set()
        self._held_for_speaker = False     # the lesson is standing still while the assistant speaks
        self._jump: Optional[str] = None   # "skip" | "repeat": asked for the step being taught
        # (topic, step) an assistant chose for the lesson to go on from
        self._goto: Optional[Tuple[int, int]] = None
        self._at: Optional[Tuple[int, int]] = None   # the step being given, or the last one that was
        self._in_step = False              # a step's explanation is being given (skip/repeat apply)
        self._walking = False              # the lesson itself is being taught (not the lobby, not the goodbye)
        self._asked_now: List[Dict[str, Any]] = []   # questions an assistant asked on the spot, waiting
        self._asked_now_n = 0
        self._asking_now = False
        self._desk_sent: Dict[str, Any] = {}
        self._roster_sent: Dict[str, Any] = {}
        self._outline_sent: Dict[str, Any] = {}
        # ── a class a person leads (the AI teacher only comes when called) ──
        self._led = False
        self._want: Optional[Dict[str, Any]] = None  # what she was called for, until she has the room
        self._call: Optional[Dict[str, Any]] = None  # what she is doing for the person who leads
        self._call_cut = False             # ... and was told to stop doing
        self._woken = False                # her face was just brought back for a call
        self._idling = False               # quiet, waiting to be called (nobody is charged)
        if cfg.led:
            self._lead_on()
        # ── suggestions for the person teaching (only while their app sends what they say) ──
        self._heard = ""                   # the last of what they said, as text; never stored
        self._heard_words = 0              # said since suggestions were last looked for
        self._suggested: List[Dict[str, Any]] = []   # on their screen now, the newest first
        self._suggested_before: List[str] = []
        self._suggested_n = 0
        self._suggest_ms: Optional[int] = None
        self._suggest_times = 0
        self._suggest_task: Optional["asyncio.Future"] = None
        self._suggest_sent: Dict[str, Any] = {}
        self._names_sent: Optional[List[str]] = None
        self._names_ms = -NAMES_EVERY_MS
        self.watch = ClassWatch(self)      # what the assistants see of the learners
        self._putting = 0                  # questions being put to the class (one can come in the middle of another)
        self._doubts_shown: List[Dict[str, Any]] = []   # the room's list of questions as every screen has it
        self._doubts_held = False          # ... and it has changed while a question is put to the class
        self._floor_reply = False          # the screen of whoever has the floor can show an answer in writing
        self.answers = ClassAnswers(self)  # questions answered in writing
        self._answers_sent: Dict[str, Any] = {}
        self._save_lock = asyncio.Lock()   # saves reach the store one at a time, newest last
        if resume:
            self._restore(resume)
            self._doubts_shown = self.doubts.public()
        self._stable = self._stable_state()

    # ── people ───────────────────────────────────────────────────────────────

    @property
    def lang(self) -> str:
        return self.cfg.language or self.plan.language or "en"

    def learners_present(self) -> List[Member]:
        return [m for m in self.members.values() if m.present and not m.staff]

    def people(self) -> int:
        return len(self.learners_present())

    def here(self) -> int:
        """Everyone in the class, staff included."""
        return sum(1 for m in self.members.values() if m.present)

    def audience(self) -> int:
        """Everyone she teaches, staff included: a teacher trying a class out
        alone is an audience, though not a learner to be marked. Not in a
        meeting: there whoever runs it always comes first, to open it. A class
        she gives there waits for learners, unless she was told to go on
        without them."""
        if self.cfg.hosted and not (self.cfg.led or self._led or self._solo):
            return self.people()
        return self.here()

    @property
    def names_hidden(self) -> bool:
        return self.cfg.hide_from_class or self.cfg.hide_from_staff

    def label(self, m: Member) -> str:
        """What a learner is called where their name is not shown."""
        return lines.say("learner_n", self.lang, n=m.n)

    def to_class(self, m: Member) -> str:
        """A learner as the class sees and hears of them."""
        return self.label(m) if self.names_hidden else first_name(m.name)

    def to_staff(self, m: Member) -> str:
        """A learner as the people who run the class see them."""
        if self.cfg.hide_from_staff:
            return self.label(m)
        # The class's own list has the label: here is who that is.
        return f"{m.name} ({self.label(m)})" if self.cfg.hide_from_class else m.name

    def asker(self, d: Doubt) -> str:
        """Whose question it is, for the people who run the class. A private
        message always has its author's own name: there it must be clear who
        needs help."""
        m = self.members.get(d.by)
        return d.who if d.care or not self.names_hidden or m is None else self.to_staff(m)

    async def hide_names(self, from_class: bool, from_staff: bool) -> None:
        """Names are kept from the class, or also from the people who run it,
        from here on. What was hidden once stays hidden."""
        cfg = self.cfg
        if (cfg.hide_from_class or not from_class) and (cfg.hide_from_staff or not from_staff):
            return
        cfg.hide_from_class, cfg.hide_from_staff = cfg.hide_from_class or from_class, cfg.hide_from_staff or from_staff
        for m in self.members.values():
            if not m.staff:
                self.scores.rename(m.identity, self.to_class(m))
        for d in self.doubts.all():
            m = self.members.get(d.by)
            if m is not None:
                d.by_name = self.to_class(m)
        self._dirty = True
        if self.members and self.phase != ENDED:
            await self._emit({"type": "leaderboard", "top": self.scores.top(self.cfg.leaderboard_top), "people": self.people()})
            await self._emit_doubts()

    @property
    def between_servers(self) -> bool:
        """Being handed to another server, or picked up from one and not
        teaching again yet: every screen shows "one moment", and nobody is
        being taught."""
        return self._coming_back or self._suspended

    @property
    def standing_still(self) -> bool:
        """Stopped because staff paused the class, or because an assistant is
        speaking to it: the AI teacher is teaching nobody until it goes on."""
        # (Where a person leads: whenever she was not called, also in the moments before she waits to be.)
        return self._standing or self._held_for_speaker or (
            self._led and self._call is None and (not self._asking_now or self._silent))

    def move_bell(self, starts_at_ms: int) -> None:
        """The class was moved while people waited for it: the lobby now
        lasts until the new time. Nothing changes once the class has begun."""
        if self.started_ms is None and not self._stop:
            self.cfg.starts_at_ms = int(starts_at_ms)

    async def on_join(self, identity: str, name: str = "", *, staff: bool = False,
                      assistant: Optional[bool] = None) -> None:
        """`assistant` = may run the class. Left out, every staff member may
        (a class with nobody assigned to it)."""
        now = self.room.now_ms()
        runs = bool(staff) if assistant is None else bool(assistant and staff)
        m = self.members.get(identity)
        if m is None:
            m = Member(identity=identity, name=name or "Learner", staff=staff, assistant=runs, joined_ms=now,
                       _since_ms=now)
            self.members[identity] = m
        else:
            if not m.present:
                m._since_ms = now
            m.present = True
            m.staff, m.assistant = staff, runs
            if name:
                m.name = name
        # Said again by the screen that is there now.
        m.camera, m.asks_in, m.screen, m.face = None, False, None, None
        if identity == self._speaker:
            self._speaker_gone_ms = None
        if identity == self._guest:
            # Came in anew: the new seat may send nothing, so their turn is over.
            await self._end_guest()
        await self.watch.gone(identity, "again")
        self._forget_desk(identity)        # a reloaded screen starts empty: it is sent everything again
        if not m.staff:
            self._solo = False             # with a learner here, she waits for them again when they are gone
            m.n = m.n or max(x.n for x in self.members.values()) + 1
            self.scores.ensure(identity, self.to_class(m))
        self._dirty = True
        await self._send(identity, self.snapshot(identity))

    async def on_leave(self, identity: str) -> None:
        m = self.members.get(identity)
        if m is None or not m.present:
            return
        m.present = False
        m.seen_ms += max(self.room.now_ms() - m._since_ms, 0)
        self._dirty = True
        if identity == self._guest:
            await self._end_guest("guest_left")
        await self.watch.gone(identity)
        if identity in self.hands:
            self.hands.remove(identity)
        if self._floor == identity:
            self._floor_text = ""      # releases the wait

    # ── inbound ──────────────────────────────────────────────────────────────

    def _allowed(self, identity: str, now: int) -> bool:
        stamps = [t for t in self._rate.get(identity, []) if now - t < RATE_WINDOW_MS]
        if len(stamps) >= RATE_MAX:
            self._rate[identity] = stamps
            return False
        stamps.append(now)
        self._rate[identity] = stamps
        return True

    async def on_message(self, identity: str, msg: Dict[str, Any], *, at_ms: Optional[int] = None) -> None:
        """One message from one learner's device. `at_ms` = when it reached
        this server (an answer is timed from then, not from when its turn
        came). Never raises: a bad message from one phone must not disturb
        the class."""
        try:
            await self._on_message(identity, msg, at_ms)
        except Exception:
            logger.exception("class %s: message from %s failed", self.cfg.class_id, identity)

    async def _on_message(self, identity: str, msg: Dict[str, Any], at_ms: Optional[int] = None) -> None:
        if not isinstance(msg, dict):
            return
        now = self.room.now_ms()
        if isinstance(at_ms, int) and not isinstance(at_ms, bool) and now - ARRIVAL_MAX_AGE_MS <= at_ms <= now:
            now = at_ms
        m = self.members.get(identity)
        kind = msg.get("type")
        if kind == "hello":
            # Who is in the class, and under what name, is decided by the room
            # (the join token), never by what a device says about itself.
            # A snapshot is the whole class: one seat gets one a second at most.
            if m is not None and self.room.now_ms() - self._hello_at.get(identity, -HELLO_EVERY_MS) >= HELLO_EVERY_MS:
                self._hello_at[identity] = self.room.now_ms()
                self._forget_desk(identity)
                await self._send(identity, self.snapshot(identity))
            return
        if m is None or self.ended or not self._allowed(identity, now):
            return
        if m.staff:
            # Staff are never marked. Only the ones who run this class may steer it.
            if kind == "control" and m.assistant:
                await self.control(str(msg.get("action") or ""), doubt_id=msg.get("doubt_id"), by=identity, data=msg)
            return
        if kind in ACTS and msg.get("up") is not False:
            m.acted_ms, m.missed = now, 0
        if kind == "answer":
            await self._on_answer(identity, msg, now)
        elif kind == "doubt":
            if self.phase != ENDED:        # what was asked is stored already
                await self.answers.take(m, msg, now)
        elif kind == "doubt_again":
            await self.answers.again(identity, msg.get("doubt_id"))
        elif kind == "doubt_close":
            self.answers.put_away(identity, msg.get("doubt_id"), msg.get("answered") is True)
        elif kind == "upvote":
            doubt_id = msg.get("doubt_id")
            if isinstance(doubt_id, str) and self.doubts.upvote(identity, doubt_id, able=msg.get("reply") is True) is not None:
                self._dirty = True
                await self._emit_doubts()
        elif kind == "hand":
            up = bool(msg.get("up"))
            if up and identity not in self.hands:
                self.hands.append(identity)
            elif not up and identity in self.hands:
                self.hands.remove(identity)
            self._dirty = True
            await self._send(identity, {"type": "hand", "up": identity in self.hands,
                                        "position": (self.hands.index(identity) + 1) if identity in self.hands else 0})
        elif kind == "camera":
            await self._on_camera(m, msg)
        elif kind == "here":
            self._on_here(m, msg, now)
        elif kind == "look":
            await self.watch.said(identity, msg)
        elif kind == "guest_mic":
            if identity != self._guest:
                return
            if msg.get("on") is True:
                if not self._guest_on:
                    self._guest_on = True
                    await self._emit(self._control_event())
            else:
                await self._end_guest(None if self._guest_on else "guest_declined")
        elif kind == "floor_say":
            said = msg.get("text")
            if self._floor == identity and self._floor_text is None and isinstance(said, str):
                self._floor_text, self._floor_reply = said.strip()[:240], msg.get("reply") is True
        elif kind == "reaction":
            emoji = str(msg.get("emoji") or "")
            if emoji in REACTIONS:
                self._reactions[emoji] += 1

    async def _on_answer(self, identity: str, msg: Dict[str, Any], now: int) -> None:
        rnd = self.round
        if rnd is None or msg.get("round_id") != rnd.round_id:
            asked = msg.get("round_id")
            await self._send(identity, {"type": "quiz_ack", "status": "closed",
                                        "round_id": asked if isinstance(asked, str) and len(asked) <= 80 else None})
            return
        status = rnd.submit(identity, now_ms=now, choice=msg.get("choice"), text_=msg.get("text"),
                            spoken=bool(msg.get("spoken")))
        a = rnd.answers.get(identity)
        await self._send(identity, {"type": "quiz_ack", "round_id": rnd.round_id, "status": status,
                                    "choice": a.choice if a else None, "text": a.text if a else None})

    def _speaker_public(self) -> Optional[Dict[str, Any]]:
        m = self.members.get(self._speaker) if self._speaker else None
        if m is None:
            return None
        return {"identity": m.identity, "name": m.name, "camera": self._speaker_camera}

    def _count_live(self) -> None:
        """A person stops speaking to the class: add the time they had it."""
        since, self._live_since_ms = self._live_since_ms, None
        if since is not None:
            self._live_ms += max(self.room.now_ms() - since, 0)

    def _topics_given(self) -> List[Dict[str, Any]]:
        """Each topic, and how much of it the AI teacher took: all, part or none."""
        out = []
        for ti, topic in enumerate(self.plan.topics):
            # A video to watch alone is never given in a room (see `_walk_on`): it is not counted.
            steps = [(ti, ci) for ci, c in enumerate(topic.concepts) if not c.is_media_task]
            taken = sum(1 for step in steps if step in self._covered)
            out.append({"title": (topic.title or "")[:120],
                        "taught": "none" if not taken else ("all" if taken >= len(steps) else "part")})
        return out

    def _guest_public(self) -> Optional[Dict[str, Any]]:
        """The learner who has a turn to speak aloud; the only learner's seat
        whose sound any device plays, and only while named here and `on`."""
        m = self.members.get(self._guest) if self._guest and self._speaker else None
        return {"identity": m.identity, "name": self.to_class(m), "on": self._guest_on} if m is not None else None

    async def _set_voice(self, identity: str, on: bool) -> bool:
        allow = getattr(self.room, "allow_voice", None)
        if allow is None:
            return False
        async with self._voice_lock:
            if on != (identity == self._guest):
                return False               # taken back, or given again, while it waited its turn
            try:
                return bool(await allow(identity, on))
            except Exception:
                logger.exception("class %s: a learner's microphone could not be switched", self.cfg.class_id)
                return False

    def _drop_guest(self) -> bool:
        """The learner's turn to speak is over: from the next `control` event no
        device plays them, and the room server closes their microphone."""
        gone, self._guest, self._guest_on = self._guest, None, False
        if gone is None:
            return False
        task = asyncio.ensure_future(self._set_voice(gone, False))
        self._voice_tasks.add(task)
        task.add_done_callback(self._voice_tasks.discard)
        return True

    async def _end_guest(self, reason: Optional[str] = None) -> None:
        """`reason` = why, for the assistant who gave the turn (None: nothing to explain)."""
        if not self._drop_guest():
            return
        if reason and self._speaker:
            await self._send(self._speaker, {"type": "control_refused", "action": "let_speak", "reason": reason})
        await self._emit(self._control_event())

    # ── the learners' own cameras, and who is here ───────────────────────────

    async def _on_camera(self, m: Member, msg: Dict[str, Any]) -> None:
        """A device says whether its camera is open, and asks to be let in
        without one. No picture comes with it."""
        if self.cfg.camera == "off":
            return
        m.camera = msg.get("on") is True
        m.asks_in = msg.get("ask") is True and not m.camera and not m.excused and self.cfg.camera == "required"
        if not m.camera:
            await self.watch.camera_shut(m.identity)
        if m.excused and msg.get("ask") is True:
            await self._send(m.identity, {"type": "camera_ok"})      # let in before: told once more
        await self._let_in_unattended()

    def _on_here(self, m: Member, msg: Dict[str, Any], now: int) -> None:
        """A device says whether the class is on its screen, and whether
        somebody sits at its camera (it looked itself; None = it cannot tell)."""
        if self.cfg.camera == "off":
            return                         # nobody was told of it in this class
        for what in ("screen", "face"):
            said = msg.get(what) if isinstance(msg.get(what), bool) else None
            if said != getattr(m, what):
                setattr(m, what, said)
                setattr(m, what + "_ms", now)

    async def _excuse(self, m: Member) -> None:
        m.excused, m.asks_in, self._dirty = True, False, True
        await self._send(m.identity, {"type": "camera_ok"})

    async def _let_in_unattended(self) -> None:
        """With nobody there to ask, a broken camera keeps no one out."""
        if any(x.present and x.assistant for x in self.members.values()):
            return
        for m in [x for x in self.members.values() if x.present and x.asks_in]:
            await self._excuse(m)

    def names_here(self) -> List[str]:
        """Who is here, by name, for the learners: only in a class set to show it."""
        if not self.cfg.show_names or self.names_hidden:
            return []
        return sorted((m.name for m in self.learners_present()), key=str.casefold)[:NAMES_SHOWN]

    async def _send_names(self) -> None:
        now = self.room.now_ms()
        if not self.cfg.show_names or now - self._names_ms < NAMES_EVERY_MS:
            return
        names = self.names_here()
        if names != self._names_sent:
            self._names_sent, self._names_ms = names, now
            await self._emit({"type": "names", "names": names})

    async def _let_speak(self, by: Optional[str], identity: Any) -> None:
        """The assistant who is speaking to the class gives one learner a turn
        to speak aloud. Nothing is heard until the learner turns their own
        microphone on."""
        m = self.members.get(identity) if isinstance(identity, str) else None
        problem = None
        if by is None or self._speaker != by or self._stop:
            problem = "not_live"
        elif m is None or m.staff or not m.present:
            problem = "guest_left"
        if problem is None and identity == self._guest:
            return
        if problem is None:
            self._drop_guest()
            self._guest, self._guest_on, self._guest_since_ms = identity, False, self.room.now_ms()
            opened = await self._set_voice(identity, True)
            if self._guest != identity:
                return                     # taken back, or they left, meanwhile: already told
            if not opened:
                self._drop_guest()
                problem = "guest_failed"
        if problem is not None:
            if by:
                await self._send(by, {"type": "control_refused", "action": "let_speak", "reason": problem})
            await self._emit(self._control_event())
            return
        self._guest_since_ms = self.room.now_ms()
        if identity in self.hands:
            self.hands.remove(identity)
            await self._send(identity, {"type": "hand", "up": False, "position": 0})
        self._dirty = True
        await self._emit(self._control_event())
        await self._send_desks()

    def _control_event(self, **over: Any) -> Dict[str, Any]:
        """How the class stands, for every screen: paused, ending, between
        servers, waiting to be started, and who (if anyone) is speaking to
        the room instead of the AI teacher."""
        event = {"type": "control", "paused": self._paused, "ending": self._stop, "handover": self._coming_back,
                 "waiting": self._waiting, "speaker": self._speaker_public(), "guest": self._guest_public(),
                 "led": self._led, "call": self._call_public(), "written": self.answers.written}
        event.update(over)
        return event

    async def control(self, action: str, *, doubt_id: Any = None, by: Optional[str] = None,
                      data: Optional[Dict[str, Any]] = None) -> None:
        """What an assistant can do: start the class, pause, resume and end
        it; speak to the room and hand it back; have a step skipped or said
        again; ask a question on the spot; mark a doubt answered or take it
        off the room's list. `by` = who asked (needed to speak to the room)."""
        data = data if isinstance(data, dict) else {}
        if action in ("remove_doubt", "answer_doubt"):
            d = self.doubts.find(doubt_id)
            if d is not None and d.care:
                # An app that does not know of private messages: it can neither hide one from the others nor close it without a name.
                await self.answers.take_care(by, d.id)
                return
        if action == "remove_doubt":
            d = self.doubts.remove(doubt_id) if isinstance(doubt_id, str) else None
            if d is not None:
                self._dirty = True
                await self.answers.tell(d)
                await self._emit_doubts()
            return
        if action == "answer_doubt":
            # The assistant answered it aloud: it is done, and its author is told.
            d = self.doubts.find(doubt_id)
            if d is not None and not d.answered and not d.removed:
                self.doubts.mark_answered([d.id])
                # What was written before it was "still not clear" is not what was said now.
                d.answer, d.answer_by, d.answer_name, d.part, d.corrected, d.done_ms = "", "", "", "", False, self.room.now_ms()
                self._dirty = True
                await self.answers.tell(d)
                await self._emit_doubts()
            return
        if action == "reply_doubt":
            await self.answers.reply(by, data)
            return
        if action == "send_drafts":
            await self.answers.send_drafts(by, data.get("doubt_ids"))
            return
        if action == "care_doubt":
            await self.answers.take_care(by, doubt_id)
            return
        if action == "answers":
            await self.answers.switch(data.get("mode"))
            return
        if action == "ask_now":
            await self._take_question(by, data)
            return
        if action == "let_speak":
            await self._let_speak(by, data.get("identity"))
            return
        if action == "excuse_camera":
            m = self.members.get(data.get("identity")) if isinstance(data.get("identity"), str) else None
            if m is not None and not m.staff:
                await self._excuse(m)
                await self._send_desks()
            return
        if action == "stop_speak":
            if by == self._speaker:
                await self._end_guest()
            return
        if action == "watch":
            await self.watch.photos(by, data.get("on") is True and not self._stop)
            return
        if action == "look":
            await self.watch.look(by, None if self._stop else data.get("identity"))
            return
        if action == "heard":
            self._hear(data)
            return
        if action == "suggestion":
            await self._use_suggestion(by, data.get("id"))
            return
        if action == "drop_suggestion":
            self._drop_suggestion(data.get("id"))
            await self._send_desks()
            return
        if action == "lead":
            await self._take_lead()
            return
        if action == "call":
            await self._called(by, data)
            return
        if action == "call_stop":
            await self._stop_call()
            return
        if action == "goto" and self._led:
            # A screen that does not know a person leads: she is called for that topic.
            await self._called(by, {**data, "what": "topic"})
            return
        if action == "goto":
            # Where the lesson goes on from: the topic (and the step in it) the assistant picked. What
            # is being explained now is left there; a question that is open is finished first.
            place = self._place(data)
            if place is None:
                if by:
                    await self._send(by, {"type": "control_refused", "action": action, "reason": "bad_topic"})
                return
            if self._stop or self.phase == ENDED:
                return
            self._goto = place
            if self._in_step and self._jump is None:
                self._jump = "skip"
            if self._walking and self.round is None and self._speaker is None:
                # Whatever she is saying stops here (an explanation, a summing up, a question
                # being read out). Only a question that is already open runs to its bell.
                await self._hush()
            await self._send_desks()
            return
        if action in ("skip", "repeat"):
            # Only the explanation being given now can be skipped or said again.
            if self._in_step and self._jump is None and not self._stop:
                self._jump = action
                await self._hush()
            return
        if action == "pause":
            if not self._paused:
                self._paused_at = self.room.now_ms()
            self._paused = True
        elif action == "resume":
            self._paused, self._paused_at = False, None
        elif action == "end":
            # A class a person leads is over when they say so: that is its proper end, not an early one.
            await self.end("ended_by_leader" if self._led else "ended_by_staff")
            return
        elif action == "start":
            if self._stop or self.phase == ENDED:
                return
            alone = self.audience() == 0 and self.here() > 0
            if alone:
                self._solo = True          # they were told that no learner is here, and she goes on (or begins) all the same
            if self.started_ms is not None or self._start_now:
                if alone:
                    await self._send_desks()
                return
            self._start_now, self._waiting = True, False
        elif action == "take_floor":
            m = self.members.get(by) if by else None
            if m is None or not m.present or self._stop or self.phase == ENDED:
                return
            if self._speaker is not None and self._speaker != by:
                # One person speaks to the room at a time.
                await self._send(by, {"type": "control_refused", "action": action, "reason": "someone_is_speaking"})
                return
            first = self._speaker is None
            if first:
                self._live_since_ms = self.room.now_ms()
            self._speaker, self._speaker_camera, self._speaker_gone_ms = by, bool(data.get("camera")), None
            if first:
                self._cuts += 1
                if self._call is not None:
                    self._cut_call()       # the person who leads takes the room back: she is not waited for
                await self._emit(self._control_event())
                await self._hush()         # she stops in the middle of her sentence, and says it again afterwards
                return
        elif action == "give_back":
            if self._speaker is None:
                return
            self._drop_guest()
            self._count_live()
            self._speaker, self._speaker_camera, self._speaker_gone_ms = None, False, None
        else:
            return
        await self._emit(self._control_event())

    async def _take_question(self, by: Optional[str], data: Dict[str, Any]) -> bool:
        """A question an assistant asks on the spot: a prompt, and either
        2 to 6 options (with or without a right one) or none (everyone
        types a short answer). It is put to the room at the next pause in
        the teacher's words. False = it was not taken (and they were told why)."""
        prompt = data.get("prompt")
        prompt = " ".join(prompt.split())[:ASKED_NOW_PROMPT_CHARS] if isinstance(prompt, str) else ""
        raw = data.get("options") if isinstance(data.get("options"), list) else []
        options = [" ".join(o.split())[:ASKED_NOW_OPTION_CHARS] for o in raw if isinstance(o, str) and o.strip()]
        correct = data.get("correct")
        correct = correct if isinstance(correct, int) and not isinstance(correct, bool) else None
        problem = None
        if self._stop or self.phase in (LOBBY, ENDED) or self.started_ms is None:
            problem = "not_in_class"
        elif not prompt:
            problem = "no_question"
        elif len(options) == 1 or len(options) > ASKED_NOW_OPTIONS or len(options) != len(raw):
            problem = "bad_options"
        elif correct is not None and not 0 <= correct < len(options):
            problem = "bad_options"
        elif len(self._asked_now) >= ASKED_NOW_MAX_WAITING:
            problem = "too_many_waiting"
        if problem is not None:
            if by:
                await self._send(by, {"type": "control_refused", "action": "ask_now", "reason": problem})
            return False
        seconds = data.get("seconds")
        kind = (rounds.MCQ if correct is not None else rounds.POLL) if options else rounds.OPEN
        if not (isinstance(seconds, int) and not isinstance(seconds, bool)):
            seconds = int(self.cfg.quiz_seconds.get(kind) or rounds.DEFAULT_SECONDS[kind])
        seconds = min(max(seconds, ASKED_NOW_SECONDS[0]), ASKED_NOW_SECONDS[1])
        self._asked_now.append({"prompt": prompt, "options": options, "correct": correct, "kind": kind,
                                "seconds": seconds})
        if by:
            await self._send(by, {"type": "control_done", "action": "ask_now", "waiting": len(self._asked_now)})
        if self._speaker is None and self.round is None:
            # She stops at once, puts the question, and picks her sentence up again.
            self._cuts += 1
            await self._hush()
        return True

    async def end(self, reason: str) -> None:
        """End the class now (staff said so, or the room is gone for good):
        the open question counts for no one, and everyone still gets their
        report. Ending wins over a handover that is under way."""
        if self.ended or self.phase == ENDED:
            return                         # already over: only the goodbye is left
        self._stop, self._paused, self._suspended = True, False, False
        self._reason = reason
        self.answers.end()
        await self.watch.end()
        self._drop_guest()
        self._count_live()
        self._speaker, self._speaker_camera, self._waiting = None, False, False
        await self._emit({"type": "control", "paused": False, "ending": True, "waiting": False, "speaker": None,
                          "guest": None, "led": self._led, "call": None, "written": False})
        await self._hush()

    def set_hold(self, name: str, on: bool) -> None:
        """Hold the lesson at its next step (the room is unreachable for a
        moment), or let it go on. Unlike a staff pause, a hold is never shown
        to learners as "paused", and one hold does not undo another."""
        if on:
            self._holds.add(name)
        else:
            self._holds.discard(name)

    async def suspend(self) -> None:
        """This server is going away (a deploy, a restart): stop here without
        ending the class. Nothing more is marked or announced, and `run`
        returns {"suspended": True}; the last save lets another server carry
        on from the current step of the lesson."""
        if self.ended or self._stop or self.phase == ENDED:
            return                         # over and stored: there is nothing to hand over
        self._suspended, self._stop, self._paused = True, True, False
        self.answers.end(moving=True)
        # Whoever was speaking to the room is asked to begin again on the next server.
        await self.watch.end()
        self._drop_guest()
        self._count_live()
        self._speaker, self._speaker_camera = None, False
        await self._emit({"type": "control", "paused": False, "ending": False, "handover": True,
                          "waiting": self._waiting, "speaker": None, "guest": None, "led": self._led, "call": None,
                          "written": self.answers.mode == "auto" and self.answers.able})
        await self._hush()

    # ── outbound helpers ─────────────────────────────────────────────────────

    async def _emit(self, event: Dict[str, Any]) -> None:
        """To everyone. Each event carries the server time and a running
        number, so a device can tell a gap (ask for a snapshot) from a repeat."""
        event.setdefault("t", self.room.now_ms())
        self._seq += 1
        event["seq"] = self._seq
        try:
            await self.room.broadcast(event)
        except Exception:
            logger.exception("class %s: broadcast %s failed", self.cfg.class_id, event.get("type"))

    async def _send(self, identity: str, event: Dict[str, Any]) -> None:
        event.setdefault("t", self.room.now_ms())
        try:
            await self.room.send(identity, event)
        except Exception:
            logger.warning("class %s: send %s to %s failed", self.cfg.class_id, event.get("type"), identity)

    async def _say(self, text_: Optional[str], *, concept_id: Optional[str] = None) -> None:
        """Speak a line to the room, a sentence group at a time, with the
        caption sent just before each group is heard. `concept_id` marks a
        concept's narration: its board elements appear at the sentence they
        are tied to (`index`). Any other line reveals nothing."""
        text_ = (text_ or "").replace(NAME_TOKEN, lines.say("everyone", self.lang)).strip()
        if not text_ or self._stop or self._silent:
            return
        segments = tutor_segments(text_)
        prepare = getattr(self.room, "prepare", None)
        i, ready = 0, False
        while i < len(segments):
            if self._stop or self._jump is not None or self._leaving():
                return
            # An assistant is speaking to the room, or has asked a question
            # on the spot: that comes first, and her words wait for it.
            if not await self._clear_to_speak():
                return
            if self._stop or self._jump is not None or self._leaving():
                return
            if not ready:
                # A room that can, gets the whole line first: it makes the voice for
                # all of it and says it in one breath, and comes back when the first
                # words are about to be heard, so each caption still lands on its words.
                ready = True
                if prepare is not None:
                    try:
                        await prepare([seg for seg, _i, _n in segments[i:]], lang=self.lang)
                    except Exception:
                        logger.exception("class %s: the line could not be made ready", self.cfg.class_id)
            segment, index, count = segments[i]
            cuts = self._cuts
            self._caption = segment
            await self._emit({"type": "say", "text": segment, "index": index, "count": count, "concept_id": concept_id})
            try:
                await self.room.speak(segment, lang=self.lang)
            except Exception as exc:
                # A voice failure must not freeze the class: the caption is
                # on screen, so give people time to read it and carry on.
                if isinstance(exc, VoiceDown):
                    logger.info("class %s: a piece went out as its caption only (%s)", self.cfg.class_id, exc)
                else:
                    logger.exception("class %s: speak failed", self.cfg.class_id)
                if cuts == self._cuts:
                    await self.room.sleep(min(max(len(segment) / 14.0, 1.5), 12.0))
            if cuts != self._cuts and not self._stop and self._jump is None and not self._leaving():
                # Cut off in the middle of this piece: it is said again, whole,
                # once the room is hers again.
                ready = False
                continue
            i += 1

    def _leaving(self) -> bool:
        """Nothing more is said of where the lesson is now: an assistant
        picked the step to teach next, or took the lead (then she is quiet,
        except for what she is called for, until she is told to stop)."""
        if not self._walking:
            return False
        if self._led:
            return self._call_cut if self._call is not None else not self._asking_now
        return self._goto is not None

    @property
    def _moving(self) -> bool:
        """The lesson leaves the step it is at: for another one, or because a person leads from now on."""
        return self._goto is not None or self._led

    def _place(self, data: Dict[str, Any]) -> Optional[Tuple[int, int]]:
        """The step of the lesson a message names (`topic`, and `step` in it:
        left out, the topic's start). None = there is no such step, or it is
        one that is never given in a room."""
        ti, ci = data.get("topic"), data.get("step")
        ci = 0 if ci is None else ci
        if any(isinstance(x, bool) or not isinstance(x, int) for x in (ti, ci)) or not 0 <= ti < len(self.plan.topics):
            return None
        concepts = self.plan.topics[ti].concepts
        if ci == 0 and data.get("step") is None:
            return (ti, 0) if any(not c.is_media_task for c in concepts) or not self._bare else None
        return (ti, ci) if 0 <= ci < len(concepts) and not concepts[ci].is_media_task else None

    @property
    def _silent(self) -> bool:
        """In a meeting a person leads she says nothing at all unless she was
        called: they are speaking there, and read their own questions out."""
        return self.cfg.hosted and self._led and self._call is None

    @property
    def _bare(self) -> bool:
        """Nothing was prepared for this class (a person teaches it in a meeting)."""
        return self.plan.total_concepts == 0

    def _more_to_teach(self) -> bool:
        """There is a step left from where the lesson stands."""
        ti, ci = self._cursor
        left = [*self.plan.topics[ti].concepts[ci:], *(c for t in self.plan.topics[ti + 1:] for c in t.concepts)] \
            if ti < len(self.plan.topics) else []
        return any(not c.is_media_task for c in left)

    # ── a class a person leads ───────────────────────────────────────────────

    def _lead_on(self) -> None:
        self._led, self._goto, self._want = True, None, None
        self.cfg.max_minutes = max(self.cfg.max_minutes or 0, self.cfg.led_max_minutes) or None

    def _call_public(self) -> Optional[Dict[str, Any]]:
        """What the AI teacher was called for. `on` = she has the room; until
        then she is getting ready and the person who called her goes on."""
        call = self._call or self._want
        if call is None:
            return None
        return {"what": call["what"], "title": call["title"], "on": self._call is not None}

    async def _take_lead(self) -> None:
        """A person leads the class from here: the AI teacher stops where she is."""
        if self._led or self._stop or self.phase == ENDED:
            return
        self._lead_on()
        self._paused, self._paused_at = False, None
        if self._walking and self.round is None and self._speaker is None:
            self._cuts += 1
            await self._hush()
        # Stored with the next beat: a server that carried the class on from an older save would teach on, over them.
        self.save_soon()
        await self._emit(self._control_event())
        await self._send_desks()

    def _call_problem(self, by: Optional[str]) -> Optional[str]:
        """Why she cannot be called just now, if she cannot."""
        if not self._led:
            return "not_led"
        if self._call is not None:
            return "busy"
        return "someone_is_speaking" if self._speaker is not None and self._speaker != by else None

    async def _called(self, by: Optional[str], data: Dict[str, Any]) -> bool:
        """The person who leads calls the AI teacher: to explain a step, to
        give a topic (from a step of it), to ask a step's question, to answer
        the class's questions, or to go on with the rest of the lesson.
        False = she does not come."""
        what, place, problem = data.get("what"), None, self._call_problem(by)
        named = data.get("topic") is not None
        if self._stop or self.phase in (LOBBY, ENDED) or self.started_ms is None:
            return False
        if problem is not None:
            pass
        elif what not in CALLS:
            problem = "not_led"
        elif what == "questions":
            if not self._can_answer():
                problem = "no_questions"
        elif what == "rest" and not named:
            if not self._more_to_teach():
                problem = "nothing_left"
        else:
            place = self._place(data)
            if place is None or (what in ("step", "quiz") and data.get("step") is None):
                problem = "bad_topic"
            elif what == "quiz" and not self.plan.topics[place[0]].concepts[place[1]].has_check:
                problem = "bad_topic"
        if problem is not None:
            if by:
                await self._send(by, {"type": "control_refused", "action": "call", "reason": problem})
            return False
        title = ""
        if place is not None:
            topic = self.plan.topics[place[0]]
            title = (topic.concepts[place[1]].title if data.get("step") is not None else "") or topic.title or ""
        self._want = {"what": what, "place": place, "title": title[:120]}
        # Her first words are made while she gets ready.
        if what == "questions":
            self._ahead(lines.say("doubts_intro", self.lang))
        elif place is not None and what in ("step", "topic"):
            first = next((c for c in self.plan.topics[place[0]].concepts[place[1]:] if not c.is_media_task), None)
            self._ahead(first.narration(self.lang) if first is not None else None)
        elif place is not None and what == "quiz":
            self._ahead(self._quiz_line(self.plan.topics[place[0]].concepts[place[1]])[0])
        self._paused, self._paused_at = False, None
        await self._emit(self._control_event())
        await self._send_desks()
        return True

    # ── suggestions for the person teaching ──────────────────────────────────

    def _hear(self, data: Dict[str, Any]) -> None:
        """A piece of what the assistant just said to the class, as text from
        their own app: for suggestions, and for what a learner is answered
        from. Kept in memory while the class runs, never stored."""
        said = data.get("text")
        said = " ".join(said.split())[:HEARD_PIECE_CHARS] if isinstance(said, str) else ""
        if not said or self._stop or self.phase in (LOBBY, ENDED) or self.started_ms is None:
            return
        self.answers.heard(said)
        self._heard = f"{self._heard} {said}".strip()[-HEARD_KEPT_CHARS:]
        self._heard_words += len(said.split())
        now = self.room.now_ms()
        if getattr(self.brain, "suggest", None) is None or self._heard_words < SUGGEST_WORDS \
                or (self._suggest_task is not None and not self._suggest_task.done()) \
                or self._suggest_times >= SUGGEST_MOST_TIMES \
                or (self._suggest_ms is not None and now - self._suggest_ms < SUGGEST_EVERY_MS):
            return
        self._heard_words, self._suggest_ms = 0, now
        self._suggest_times += 1
        self._suggest_task = asyncio.ensure_future(self._suggest())

    async def _suggest(self) -> None:
        """Ask the model once, and put what it suggests on the assistants' screens."""
        # Only in a class a person leads can the AI teacher be called for one thing and hand back.
        explain = self._led
        places = [(ti, ci) for ti, t in enumerate(self.plan.topics) for ci, c in enumerate(t.concepts)
                  if not c.is_media_task and (ti, ci) not in self._covered] if explain else []

        def titled(place: Tuple[int, int]) -> str:
            topic = self.plan.topics[place[0]]
            step = topic.concepts[place[1]].title or ""
            return f"{topic.title}: {step}" if topic.title and step else (step or topic.title or "")
        got = await self._ask_brain(self.brain.suggest(
            heard=self._heard, lesson_title=self.cfg.title or self.plan.slide_title, steps=[titled(p) for p in places],
            before=self._suggested_before[-SUGGEST_BEFORE:], explain=explain, lang=self.lang))
        if self._stop or self.phase == ENDED or not isinstance(got, list):
            return
        new = []
        for s in got:
            item = dict(s)
            if item.get("kind") == "step":
                if not 0 <= item["n"] < len(places):
                    continue
                place = places[item.pop("n")]
                item.update(topic=place[0], step=place[1], title=titled(place)[:120])
            told = str(item.get("prompt") or item.get("title") or "")
            if told.lower() in [b.lower() for b in self._suggested_before]:
                continue
            self._suggested_n += 1
            self._suggested_before.append(told)
            new.append({"id": f"s{self._suggested_n}", **item})
        if new:
            self._suggested = (new + self._suggested)[:SUGGEST_KEPT]
            await self._send_desks()

    def _drop_suggestion(self, sid: Any) -> None:
        self._suggested = [s for s in self._suggested if s["id"] != sid]

    async def _use_suggestion(self, by: Optional[str], sid: Any) -> None:
        """The assistant chose one: only now does it reach the class."""
        s = next((x for x in self._suggested if x["id"] == sid), None)
        if s is None or self._stop or self.phase in (LOBBY, ENDED) or self.started_ms is None:
            return
        if s["kind"] == "quiz":
            taken = await self._take_question(by, {"prompt": s["prompt"], "options": s["options"], "correct": s["correct"]})
        elif s["kind"] == "step":
            taken = await self._called(by, {"what": "step", "topic": s["topic"], "step": s["step"]})
        else:
            problem = self._call_problem(by)
            taken = problem is None
            if problem is not None and by:
                await self._send(by, {"type": "control_refused", "action": "call", "reason": problem})
            if taken:
                self._want = {"what": "say", "place": None, "title": s["title"], "say": s["say"], "board": s["board"]}
                self._ahead(s["say"])
                self._paused, self._paused_at = False, None
                await self._emit(self._control_event())
        if taken:
            self._drop_suggestion(sid)
            await self._send_desks()

    async def _say_suggested(self, call: Dict[str, Any]) -> None:
        """A short explanation the person teaching picked: on a clean board, once."""
        if not await self._gate() or self._leaving():
            return
        self._suggested_n += 1
        key = f"now-{self._suggested_n}"
        ops = [{"op": "heading", "id": f"{key}-h", "text": call["title"], "level": 2}]
        ops += [{"op": "text", "id": f"{key}-{n}", "text": row} for n, row in enumerate(call["board"])]
        await self._board(clear=True, ops=ops, topic=None)
        self.answers.note("said", title=call["title"], said=call["say"], board=call["board"])
        await self._say(call["say"])

    def _can_answer(self) -> bool:
        return bool(self.doubts.open_count() or self.doubts.waiting_count()
                    or any((m := self.members.get(h)) is not None and m.present for h in self.hands))

    def _cut_call(self) -> None:
        self._call_cut = True
        if self._floor is not None and self._floor_text is None:
            self._floor_text = ""          # releases the wait for a learner's question

    async def _stop_call(self) -> None:
        """What she was called for is called off. A question that is open runs to its bell."""
        if self._call is None:
            if self._want is None:
                return
            self._want = None
            await self._emit(self._control_event())
            return
        if self._call_cut:
            return
        self._cut_call()
        if self.round is None:
            self._cuts += 1
            await self._hush()

    async def _lead(self) -> bool:
        """A person leads the class: wait to be called, do that one thing,
        and be quiet again. True = the AI teacher was given the rest of the
        lesson; False = the class is over."""
        if self.phase != TEACHING:
            await self._set_phase(TEACHING)
        while self._led:
            if not await self._wait_for_call():
                return False
            await self._do_call()
            if self._stop:
                return False
        return True

    async def _wait_for_call(self) -> bool:
        """Quiet until she is called. Nobody is charged, and the face is put
        down after a while. False = the class should stop."""
        since = alone = None
        self._idling = True
        try:
            while True:
                if not await self._gate(idle=True):
                    return False
                if self._want is not None:
                    if self._resting:
                        # The person goes on speaking while her face comes back.
                        await self._wake()
                        self._woken = True
                        continue           # then look again: she may have been called off meanwhile
                    return True
                now = self.room.now_ms()
                since = now if since is None else since
                if not self._resting and now - since >= self.cfg.speaker_rest_seconds * 1000:
                    await self._rest()
                if any(m.present and m.assistant for m in self.members.values()):
                    alone = None
                else:
                    alone = now if alone is None else alone
                    if self.cfg.leader_gone_seconds and now - alone >= self.cfg.leader_gone_seconds * 1000:
                        if not (self.cfg.leader_gone_takes_back and self._more_to_teach()):
                            self._reason = self._reason or "leader_left"
                            return False
                        if self.people() > 0:
                            self._want = {"what": "rest", "place": None, "title": ""}
                            continue
                await self.room.sleep(TICK_SECONDS)
        finally:
            self._idling = False

    async def _do_call(self) -> None:
        """She has the room, does what she was called for, and gives it back."""
        call, self._want = self._want, None
        if call is None or self._stop:
            return
        what, place = call["what"], call["place"]
        woken, self._woken = self._woken, False
        self._call, self._call_cut = call, False
        if self._speaker is not None:
            self._drop_guest()
            self._count_live()
            self._speaker, self._speaker_camera, self._speaker_gone_ms = None, False, None
        self._caption = None
        if what == "rest":
            self.answers.note("led", place or self._cursor)      # what they taught before it can still be asked about
            self._led, self._call, self._goto = False, None, place
            ti, ci = self._cursor
            self.done = sum(len(t.concepts) for t in self.plan.topics[:ti]) + ci
        self._dirty = True
        await self._emit(self._control_event())
        await self._send_desks()
        try:
            if what != "rest":
                self._ahead(lines.say("back_to_teacher", self.lang))
            if woken and self.cfg.call_settle_seconds:
                await self.room.sleep(self.cfg.call_settle_seconds)
            if what == "say":
                await self._say_suggested(call)
            elif what == "questions":
                await self._doubt_break(self.plan.topics[min(self.topic_i, len(self.plan.topics) - 1)])
            elif what == "topic" and place is not None:
                await self._give(place[0], range(place[1], len(self.plan.topics[place[0]].concepts)), recap=True)
            elif what == "step" and place is not None:
                await self._give(place[0], [place[1]], ask=False)
            elif what == "quiz" and place is not None:
                await self._give(place[0], [place[1]], explain=False)
            if what != "rest" and not self._leaving():
                await self._say(lines.say("back_to_teacher", self.lang))
        finally:
            if self._call is not None:
                self._call, self._call_cut, self._jump, self._caption = None, False, None, None
                if not self._stop:
                    if self.phase != TEACHING:
                        await self._set_phase(TEACHING)
                    await self._emit(self._control_event())
                    await self._send_desks()

    async def _give(self, ti: int, steps: Any, *, explain: bool = True, ask: bool = True, recap: bool = False) -> None:
        """These steps of a topic, for the person who leads: explained, asked
        about, or both; and the topic summed up when it was given to its end."""
        topic, first = self.plan.topics[ti], True
        self.topic_i = ti
        for ci in steps:
            concept = topic.concepts[ci]
            if concept.is_media_task:
                continue
            if not await self._gate() or self._leaving():
                return
            self._at = (ti, ci)
            await self._send_desks()
            if first:
                first = False
                # The board as the lesson has it here; for a question alone, with its own step drawn too.
                await self._board(clear=True, ops=self._ops_before(topic, ci if explain else ci + 1), topic=topic)
            asks = ask and concept.has_check
            skipped = saved = False
            if asks:
                self._ahead(self._quiz_line(concept)[0])
            if explain:
                skipped = await self._explain(topic, concept)
                if self._stop or self._leaving():
                    return                 # left in the middle: not a step that was given
            if asks and not skipped:
                if not await self._gate() or self._leaving():
                    return
                # A question asked alone moves the lesson nowhere: it goes on from where it was.
                saved = await self._quiz(concept, after=(ti, ci + 1) if explain else None)
            if self._stop:
                return
            if not explain:
                await self._advance(*self._cursor)     # its marks are kept from here
                continue
            if not skipped and not saved:
                self._covered.add((ti, ci))
            # Never fewer than before: steps the person gave themselves were counted when she was given the rest, and
            # a lesson given to its end stays given when she is called for a step of it once more.
            self.done = max(self.done, len(self._covered))
            await self._advance(ti, ci + 1)
            await self._emit({"type": "progress", "progress": self.progress()})
        if recap and not self._leaving() and not self._stop:
            await self._recap(topic)
            if not self._leaving() and not self._stop:
                await self._advance(ti + 1, 0)

    async def _explain(self, topic: sm.Topic, concept: sm.Concept) -> bool:
        """A step's explanation. An assistant may have it said again, or
        skipped (True: its question is then skipped with it)."""
        self._jump, self._in_step = None, True
        new = self._at is not None and self.answers.taught.number_of(self._at) is None
        try:
            await self._teach(topic, concept)
            while self._jump == "repeat" and not self._stop:
                self._jump = None
                await self._say(lines.say("say_again", self.lang))
                await self._teach(topic, concept, again=True)
        finally:
            self._in_step = False
        skipped, self._jump = self._jump == "skip", None
        if new and (skipped or self._leaving()):
            # Nobody heard its end, and no answer may rest on that. (On a server that goes away it stays: the next one gives it again.)
            self.answers.note("cut", self._at)
        return skipped

    async def _clear_to_speak(self) -> bool:
        """Wait while an assistant is speaking to the room, and put any
        question asked on the spot. True = the AI teacher may speak now;
        False = the class is stopping. While she waits for the assistant,
        nobody is being taught by her (and the class is not charged)."""
        if self._asking_now:
            # Inside a question asked on the spot: its own lines are simply
            # left unsaid while the assistant is the one speaking.
            return self._speaker is None and not self._stop
        waited, since = False, 0
        try:
            while not self._stop:
                if self._asked_now and self.round is None:
                    self._held_for_speaker = False
                    if self._resting and self._speaker is None and self.audience() > 0 and not self._silent:
                        await self._wake()
                    await self._ask_now(self._asked_now.pop(0))
                    continue
                if self._speaker is None:
                    break
                if self._led and (self._want is not None if self._idling else self._leaving()):
                    break                  # called while the person speaks, or told to stop: not a wait for their last word
                now = self.room.now_ms()
                if not waited:
                    waited, since = True, now
                self._held_for_speaker = True
                m = self.members.get(self._speaker)
                if m is None or not m.present:
                    # Their connection dropped: the room is not left in silence for long.
                    self._speaker_gone_ms = self._speaker_gone_ms if self._speaker_gone_ms is not None else now
                    if now - self._speaker_gone_ms >= self.cfg.speaker_gone_seconds * 1000:
                        self._drop_guest()
                        self._count_live()
                        self._speaker, self._speaker_camera, self._speaker_gone_ms = None, False, None
                        await self._emit(self._control_event())
                        break
                else:
                    self._speaker_gone_ms = None
                if self._out_of_time(now):
                    break                  # the next step of the lesson ends the class
                if not self._resting and now - since >= self.cfg.speaker_rest_seconds * 1000:
                    await self._rest()
                await self.room.sleep(TICK_SECONDS)
        finally:
            self._held_for_speaker = False
        if self._stop:
            return False
        if waited:
            if self._resting and self.audience() > 0 and not self._led:
                await self._wake()
            self._caption = None
        return True

    async def _ask_now(self, spec: Dict[str, Any]) -> None:
        """Put a question an assistant asked on the spot: timed like any
        other, marked when it has a right answer, and kept in the report.
        Afterwards the class is where it was."""
        before_phase, before_reveal = self.phase, self.last_reveal
        self._asking_now = True
        try:
            self._asked_now_n += 1
            now = self.room.now_ms()
            kind = spec["kind"]
            rnd = rounds.QuizRound(round_id=f"now-{self._asked_now_n}-{now}", kind=kind, prompt=spec["prompt"],
                                   options=list(spec["options"]), concept_id=None, opens_at_ms=now,
                                   closes_at_ms=now + int(spec["seconds"]) * 1000, correct_index=spec["correct"],
                                   number=0)
            if not await self._put(f"{_closed(lines.say('ask_now', self.lang))} {rnd.prompt}", rnd, whatever=True):
                self.round = None
                return
            rnd.grade()
            graded = kind == rounds.MCQ
            for a in rnd.answers.values():
                st = self.scores.ensure(a.identity)
                if a.correct is None:
                    a.gained = scoring.PARTICIPATION_POINTS
                else:
                    a.gained = scoring.points_for(correct=bool(a.correct), elapsed_ms=a.at_ms, window_ms=rnd.window_ms,
                                                  streak_before=st.streak, speed=True)
                self.scores.record(a.identity, correct=a.correct, gained=a.gained, concept_id=None)
            result = rnd.result(people=self.people())
            self.round = None
            if graded:
                self.marked += 1           # a result is out of these too (where a person teaches, most are asked like this)
            # The marks are in: from here a server that carries the class on has them.
            self._stable = self._stable_state()
            saving = asyncio.ensure_future(self._save_marks(rnd, result, graded, step=True))
            self.last_reveal = {
                "type": "quiz_reveal", "round_id": rnd.round_id, "kind": rnd.kind, "answered": result.answered,
                "people": result.people, "counts": result.counts, "correct_index": result.correct_index,
                "correct_text": result.correct_text, "percent_correct": result.percent_correct if graded else None,
                "fastest": None,
            }
            await self._set_phase(REVEAL)
            await self._emit(dict(self.last_reveal))
            self.answers.over(prompt=rnd.prompt, options=rnd.options, right=result.correct_text if graded else None)
            await self._private_results(rnd, concept=None, graded=graded)
            await self._emit({"type": "leaderboard", "top": self.scores.top(self.cfg.leaderboard_top),
                              "people": self.people()})
            if graded and result.correct_text:
                key = lines.reveal_key(result.percent_correct, result.answered)
                say = lines.say("reveal_mid" if key == "reveal_low" else key, self.lang,
                                percent=result.percent_correct, answer=result.correct_text)
            else:
                say = lines.say("answers_in", self.lang)
            await self._say(say)
            # With nothing said over it, the result stays up long enough to be read.
            await self.room.sleep(max(self.cfg.reveal_pause_seconds, SILENT_REVEAL_SECONDS) if self._silent
                                  else self.cfg.reveal_pause_seconds)
            await saving
        finally:
            self._asking_now = False
            self.last_reveal = before_reveal
            if not self._stop and self.phase != before_phase:
                await self._set_phase(before_phase)

    def _ahead(self, text_: Optional[str]) -> None:
        """A line that is sure to be said soon (the question after this
        explanation, the next explanation while a question is open): have its
        voice made now, so the teacher does not fall silent while it is made.
        Nothing is said. The text must be exactly what `_say` will be given."""
        make = getattr(self.room, "make_ahead", None)
        text_ = (text_ or "").replace(NAME_TOKEN, lines.say("everyone", self.lang)).strip()
        if make is None or not text_ or self._stop:
            return
        try:
            make([seg for seg, _i, _n in tutor_segments(text_)], lang=self.lang)
        except Exception:
            logger.debug("class %s: a line could not be made ahead", self.cfg.class_id, exc_info=True)

    async def _hush(self) -> None:
        """The class is stopping in the middle of a line: stop the voice now,
        not at the end of the sentence."""
        hush = getattr(self.room, "hush", None)
        if hush is None:
            return
        try:
            await hush()
        except Exception:
            logger.exception("class %s: the room could not be hushed", self.cfg.class_id)

    async def _set_phase(self, phase: str) -> None:
        self.phase = phase
        event = {"type": "phase", "phase": phase, "progress": self.progress()}
        if phase == LOBBY:
            event["starts_at_ms"] = self._starts_at_ms
        await self._emit(event)

    async def _board(self, *, clear: bool, ops: List[Dict[str, Any]], topic: Optional[sm.Topic],
                     concept_id: Optional[str] = None) -> None:
        if clear:
            self._board_ops = []
        self._board_topic_id = topic.id if topic else None
        self._board_ops.extend(ops)
        if clear or ops:
            await self._emit({"type": "board", "clear": clear, "ops": ops, "topic_id": self._board_topic_id,
                              "concept_id": concept_id})

    async def _gate(self, *, idle: bool = False) -> bool:
        """Between steps: wait out a pause, and wait while the room is empty
        (nobody is taught, nothing is spent). False when the class should
        stop: ended, out of time, or empty for too long after its doors
        have closed. `idle` = she is only waiting to be called: whoever
        speaks goes on when a call has come, and her face is left down."""
        try:
            while not self._stop:
                now = self.room.now_ms()
                if self._out_of_time(now):
                    self._reason = self._reason or "time_limit"
                    return False
                if self._paused and self.cfg.pause_max_seconds and self._paused_at is not None \
                        and now - self._paused_at >= self.cfg.pause_max_seconds * 1000:
                    # A pause nobody ended (the laptop was closed): carry on.
                    self._paused, self._paused_at = False, None
                    await self._emit(self._control_event(paused=False, ending=False))
                    continue
                if self._holds:
                    await self.room.sleep(0.5)
                    continue
                if self._coming_back and (self._speaker is not None or self._paused or self._asked_now):
                    # A person has the class before the AI teacher is back in it: it goes on with them.
                    await self._back()
                    continue
                if self._led and self._leaving() and not idle:
                    return True            # a person leads now, or she was told to stop: the caller looks at that first
                if idle and self._want is not None and not self._asked_now:
                    return True
                if self._speaker is not None or (self._asked_now and self.round is None):
                    # Also while paused: the assistant paused her to speak, or to ask something.
                    await self._clear_to_speak()
                    continue               # then look again: it may have been paused or ended meanwhile
                self._standing = self._paused
                if self._paused:
                    await self.room.sleep(0.5)
                    continue
                if self.cfg.empty_end_seconds and self.audience() == 0:
                    if self._empty_since is None:
                        self._empty_since = now
                    empty_for = now - self._empty_since
                    # Whoever runs a meeting may still be there, waiting for learners: that is no empty class.
                    self._deserted_since = None if self.here() else (now if self._deserted_since is None else self._deserted_since)
                    # While the doors are open the rest of the batch may still
                    # come: waiting costs nothing, ending would shut them out.
                    if self._deserted_since is not None and now - self._deserted_since >= self.cfg.empty_end_seconds * 1000 \
                            and now >= (self.cfg.doors_close_ms or 0):
                        self._reason = self._reason or "empty"
                        return False
                    if empty_for >= REST_AFTER_EMPTY_MS and not self._resting:
                        await self._rest()
                    await self.room.sleep(1.0)
                    continue
                self._empty_since = self._deserted_since = None
                if self._resting and not idle:
                    await self._wake()
                return True
            return False
        finally:
            self._standing = False

    def _out_of_time(self, now: int) -> bool:
        """The class has had its full length. One in a meeting has it from its
        bell on: people may be in there well before."""
        if not self.cfg.max_minutes or self.started_ms is None:
            return False
        since = max(self.started_ms, self.cfg.starts_at_ms or 0) if self.cfg.hosted else self.started_ms
        return now - since >= self.cfg.max_minutes * 60_000

    async def _rest(self) -> None:
        """Nobody has been here for a while: put down what costs money while
        it is on (the face). The class itself waits."""
        self._resting = True
        rest = getattr(self.room, "rest", None)
        if rest is None:
            return
        try:
            await rest()
        except Exception:
            logger.exception("class %s: the room could not be rested", self.cfg.class_id)

    async def _wake(self) -> None:
        """Someone is back in a room that was resting: the face comes back
        before the lesson goes on."""
        self._resting = False
        await self._warm_up_now()

    async def _ask_brain(self, coro: Any) -> Any:
        try:
            return await asyncio.wait_for(coro, timeout=BRAIN_TIMEOUT_SECONDS)
        except Exception:
            logger.warning("class %s: model call failed; using the fallback", self.cfg.class_id, exc_info=True)
            return None

    async def _pulse(self) -> None:
        """Small, steady room signals: how many are here, and the reactions
        of the last couple of seconds as one total."""
        try:
            while not self.ended:
                await self.room.sleep(PULSE_SECONDS)
                n = self.people()
                if n != self._people_sent:
                    self._people_sent = n
                    await self._emit({"type": "people", "count": n})
                if self._reactions:
                    counts, self._reactions = dict(self._reactions), Counter()
                    await self._emit({"type": "reactions", "counts": counts})
                if self.room.now_ms() - self._doubt_checked_ms >= DOUBT_CHECK_EVERY_MS:
                    self._look_at_doubts()
                if self._guest is not None and not self._guest_on \
                        and self.room.now_ms() - self._guest_since_ms >= GUEST_WAIT_MS:
                    await self._end_guest("guest_no_answer")
                await self._let_in_unattended()
                try:
                    await self.answers.pulse()
                except Exception:
                    logger.exception("class %s: the written answers skipped a beat", self.cfg.class_id)
                await self.watch.pulse()
                await self._send_names()
                await self._send_desks()
                # Not before this server has begun to teach again: until then the
                # save of the server before it stands (it may be storing an ending).
                if self._dirty and self.phase != ENDED and not self._stop and not self._coming_back \
                        and self.room.now_ms() - self._last_save_ms >= CHECKPOINT_EVERY_MS:
                    await self._save_checkpoint()
        except asyncio.CancelledError:
            pass

    def desk(self) -> Dict[str, Any]:
        """What an assistant sees that learners do not: every open doubt
        (also the ones waiting to be looked at and the ones held back from
        the room, each with who asked it), the raised hands, and how the
        class stands."""
        # (One whose words may come from a learner in trouble is there a few seconds later, as what it is.)
        open_doubts = [d for d in self.doubts.all() if d.open and (d.care or not d.worry)]
        # Of the private ones every learner's first, then every learner's second, and so on: whoever writes many
        # hides nobody else's, and no question.
        turns: Dict[str, int] = {}
        private = []
        for d in open_doubts:
            if d.care:
                turns[d.by] = turns.get(d.by, 0) + 1
                private.append((turns[d.by], d))
        private.sort(key=lambda turn: turn[0])
        questions = sorted((d for d in open_doubts if not d.care), key=lambda d: (d.again == 0, -d.votes, d.at_ms))
        hands = [m for h in self.hands if (m := self.members.get(h)) is not None and m.present]
        return {
            "type": "desk",
            # state "held" for a private message too: an app that does not know of `care` shows it as kept from the room.
            "doubts": [{"id": d.id, "text": d.text, "by": self.asker(d), "votes": d.votes, "state": "held" if d.care else d.state,
                        "spoken": d.spoken, **self.answers.more(d)}
                       for d in [*(d for _turn, d in private[:DESK_DOUBTS]), *questions[:DESK_DOUBTS]]],
            "doubts_open": len(open_doubts),
            "private_open": len(private),
            "taken": self.answers.taken(),
            "hands": [{"identity": m.identity, "name": self.to_staff(m)} for m in hands[:DESK_HANDS]],
            "hands_up": len(hands),
            "people": self.people(),
            # In a meeting: she waits for a learner to come (or for whoever runs it to say "start": on without them).
            "no_learner": self.cfg.hosted and self.people() == 0 if self.phase == LOBBY else self.audience() == 0 and self.phase != ENDED,
            "staff": sum(1 for m in self.members.values() if m.present and m.staff),
            "questions_waiting": len(self._asked_now),
            "step": {"can_jump": self._in_step and self._jump is None},
            # The lesson, topic by topic: where it is, and where the assistant sent it next (if anywhere).
            "outline": [] if self._bare else [{"title": (t.title or "")[:120]} for t in self.plan.topics[:DESK_TOPICS]],
            "topic_index": self.topic_i,
            "going_to": self._goto[0] if self._goto is not None else None,
            # Exactly: [topic, step] of the step being given (or the last one that was), and of the one she was sent to.
            "at": list(self._at) if self._at is not None else None,
            "going_to_step": list(self._goto) if self._goto is not None else None,
            # Can she be called to answer the class, and to go on with the rest of the lesson?
            "can_answer": self._can_answer(),
            "more_to_teach": self._more_to_teach(),
        }

    def outline(self) -> Dict[str, Any]:
        """The lesson for the assistants, step by step: what each is about,
        whether it has a question, and whether the AI teacher has given it.
        `i` = the step's place in its topic (one that is never given in a
        room is left out). Sent apart from the desk, which changes all the time."""
        topics, left = [], OUTLINE_STEPS
        for ti, topic in enumerate([] if self._bare else self.plan.topics[:DESK_TOPICS]):
            steps = [{"i": ci, "title": (c.title or "")[:100], "quiz": bool(c.has_check), "done": (ti, ci) in self._covered}
                     for ci, c in enumerate(topic.concepts) if not c.is_media_task][:left]
            left -= len(steps)
            topics.append({"title": (topic.title or "")[:120], "steps": steps})
        return {"type": "outline", "topics": topics}

    def roster(self) -> Dict[str, Any]:
        """Who came, by name, for the assistants only (learners never see each
        other): the ones here first, then the ones who left. `now` = has
        answered the question that is open; None when none is."""
        came = sorted((m for m in self.members.values() if not m.staff), key=lambda m: (not m.present, m.joined_ms))
        rnd = self.round if self.round is not None and not self.round.closed else None
        now = self.room.now_ms()
        people = []
        for m in came[:ROSTER_PEOPLE]:
            st = self.scores.get(m.identity)
            people.append({"identity": m.identity, "name": self.to_staff(m), "here": m.present, "hand": m.identity in self.hands,
                           "answered": st.answered if st else 0, "correct": st.correct if st else 0,
                           "points": st.points if st else 0,
                           "now": (m.identity in rnd.answers) if rnd is not None else None,
                           **({"camera": m.camera, "asks_in": m.asks_in} if self.cfg.camera != "off" else {}),
                           **(activeness(m, now) if m.present else {})})
        here = sum(1 for m in came if m.present)
        return {"type": "roster", "people": people, "here": here, "left": len(came) - here}

    def _forget_desk(self, identity: str) -> None:
        self._desk_sent.pop(identity, None)
        self._roster_sent.pop(identity, None)
        self._outline_sent.pop(identity, None)
        self._suggest_sent.pop(identity, None)
        self._answers_sent.pop(identity, None)

    async def _send_desks(self) -> None:
        """Each assistant in the room is sent their desk, and the list of who
        came, when it has changed."""
        here = [m.identity for m in self.members.values() if m.present and m.assistant]
        for gone in [i for i in self._desk_sent if i not in here]:
            self._forget_desk(gone)
        if not here:
            return
        desk, roster, outline = self.desk(), self.roster(), self.outline()
        suggested = {"type": "suggestions", "items": [dict(s) for s in self._suggested]}
        answered = self.answers.public()
        for identity in here:
            if self._answers_sent.get(identity) != answered:
                self._answers_sent[identity] = answered
                await self._send(identity, dict(answered))
            if self._suggest_sent.get(identity) != suggested:
                self._suggest_sent[identity] = suggested
                await self._send(identity, dict(suggested))
            if self._outline_sent.get(identity) != outline:
                self._outline_sent[identity] = outline
                await self._send(identity, dict(outline))
            if self._roster_sent.get(identity) != roster:
                self._roster_sent[identity] = roster
                await self._send(identity, dict(roster))
            if self._desk_sent.get(identity) != desk:
                self._desk_sent[identity] = desk
                await self._send(identity, dict(desk))

    def _look_at_doubts(self) -> None:
        """Start looking at the doubts that are waiting, unless a look is
        already under way."""
        if self.brain is None or self._stop or self.phase == ENDED or not self.doubts.waiting(1):
            return
        if self._doubt_check is None or self._doubt_check.done():
            self._doubt_check = asyncio.ensure_future(self._check_doubts())

    async def _emit_doubts(self) -> None:
        """The room's list of questions, to every screen. While a question is
        put to the class nothing is added to it: what a classmate asks may
        give it away. What is taken off it goes at once."""
        items = self.doubts.public()
        self._doubts_held = self.answers.quiet
        if self._doubts_held:
            on = {d.id for d in self.doubts.all() if d.checked and d.open and not d.passed}
            items = [item for item in self._doubts_shown if item["id"] in on]
            if len(items) == len(self._doubts_shown):
                return
        self._doubts_shown = items
        await self._emit({"type": "doubts", "items": items})

    async def _show_doubts_held(self) -> None:
        if self._doubts_held:
            await self._emit_doubts()

    async def _check_doubts(self) -> None:
        """Look at the doubts that are waiting, a batch in one call: the ones
        found fit go on the room's list, the others stay with the class
        record for the human teacher. When the model cannot be asked, they
        keep waiting, and the room does not see them."""
        check = getattr(self.brain, "check_texts", None)
        batch = self.doubts.waiting(DOUBT_CHECK_BATCH)
        if check is None or not batch:
            return
        self._doubt_checked_ms = self.room.now_ms()
        try:
            verdicts = await asyncio.wait_for(
                check(texts=[d.text for d in batch], kind="question",
                      lesson_title=self.cfg.title or self.plan.slide_title, lang=self.lang),
                timeout=CHECK_TIMEOUT_SECONDS)
        except asyncio.CancelledError:
            raise
        except Exception:
            logger.warning("class %s: doubts could not be looked at", self.cfg.class_id, exc_info=True)
            verdicts = None
        if not isinstance(verdicts, list) or len(verdicts) != len(batch):
            for d in batch:
                d.tries += 1
            return
        shown = False
        for d, ok in zip(batch, verdicts):
            if d.checked is None and d.open:       # else settled while the model was thinking
                shown = await self.answers.judged(d, ok) or shown
        if shown:
            await self._emit_doubts()

    # ── what a learner's screen needs ───────────────────────────────────────

    def progress(self) -> Dict[str, Any]:
        total = self.plan.total_concepts or 1
        topic = self.plan.topics[self.topic_i] if 0 <= self.topic_i < len(self.plan.topics) else None
        return {"topic_index": self.topic_i, "topic_count": len(self.plan.topics),
                "topic_title": topic.title if topic else "", "done": self.done, "total": total,
                "percent": int(100 * min(self.done, total) / total)}

    def _you(self, identity: str, ranks: Optional[Dict[str, int]] = None) -> Optional[Dict[str, Any]]:
        st = self.scores.get(identity)
        if st is None:
            return None
        rank = ranks.get(identity) if ranks is not None else self.scores.rank_of(identity)
        return {"points": st.points, "streak": st.streak, "rank": rank, "of": len(self.scores),
                "correct": st.correct, "answered": st.answered,
                # Which of the list they are, where it does not have their name.
                **({"name": st.name} if self.names_hidden else {})}

    def snapshot(self, identity: str) -> Dict[str, Any]:
        """Everything a device needs to draw the class as it is right now:
        sent on join, so a late or reconnecting learner lands mid-class."""
        now = self.room.now_ms()
        rnd = self.round
        open_round = None
        if rnd is not None and not rnd.closed:
            open_round = rnd.public(now)
            mine = rnd.answers.get(identity)
            open_round["your_choice"] = mine.choice if mine else None
            open_round["your_text"] = mine.text if mine else None
            open_round["locked"] = mine is not None
        m = self.members.get(identity)
        return {
            "type": "snapshot", "server_ms": now, "seq": self._seq, "phase": self.phase,
            "progress": self.progress(), "starts_at_ms": self._starts_at_ms,
            "class": {"id": self.cfg.class_id, "title": self.cfg.title or self.plan.slide_title,
                      "teacher_name": self.cfg.teacher_name, "language": self.lang},
            "board": {"topic_id": self._board_topic_id, "ops": list(self._board_ops)},
            "caption": self._caption, "round": open_round,
            "reveal": self.last_reveal if self.phase == REVEAL else None,
            "you": self._you(identity), "leaderboard": self.scores.top(self.cfg.leaderboard_top),
            "doubts": self._doubts_shown if self.answers.quiet else self.doubts.public(), "people": self.people(),
            # This device's own doubts that are still open, with where each stands
            # (waiting to be looked at | shown to the room | held back).
            "my_doubts": [{"id": d.id, "text": d.text, "state": plain(d)} for d in self.doubts.all()
                          if d.by == identity and not (d.answered or d.removed or d.chat or d.care)][-doubts_mod.MAX_OPEN_PER_LEARNER:],
            # The same with what became of each, for an app that shows answers in writing.
            "my_questions": self.answers.mine(identity), "got": self.answers.got(identity),
            # a question typed now is answered in writing, when it was taught
            "written": self.answers.written,
            "hand": identity in self.hands, "staff": bool(m and m.staff), "paused": self._paused,
            # between two servers: this one is leaving, or has not begun to teach again
            "handover": self.between_servers,
            # runs this class with the AI teacher (may start, pause, speak, ask a question)
            "assistant": bool(m and m.assistant),
            # the bell has rung and the class waits for an assistant to start it
            "waiting": self._waiting,
            # the assistant speaking to the room right now, in place of the AI teacher
            "speaker": self._speaker_public(),
            # the learner who has a turn to speak aloud to the class
            "guest": self._guest_public(),
            # a person leads the class, and what the AI teacher was called for (if anything)
            "led": self._led, "call": self._call_public(),
            # may be here without the camera this class asks for
            "camera_ok": bool(m and (m.staff or m.excused)),
            # who is here, by name (empty in a class that does not show it)
            "names": self.names_here(),
            # the assistants' seats this device sends its small photos to (None: nobody is looking)
            "watched": self.watch.public(),
        }

    # ── the class ────────────────────────────────────────────────────────────

    async def run(self) -> Dict[str, Any]:
        """Run the class to its end and return the summary that was stored;
        or, after `suspend`, stop where it is and return {"suspended": True}."""
        self._pulse_task = asyncio.ensure_future(self._pulse())
        try:
            if self._ending is not None:
                return await self._finish_carried()
            if not self._answers_resolved:
                await self._resolve_answers()
            if self._resumed:
                if self._led:
                    self._resting = True   # quiet until she is called: her face comes then
                else:
                    # What is said first after the gap is made while the face comes back.
                    self._ahead(lines.say("resumed", self.lang))
                    self._ahead(self._line_after(self._cursor[0], self._cursor[1] - 1))
                    await self._warm_up()
                go = (self._led or await self._gate()) and await self._back()
                self._coming_back = False
                if go:
                    await self._set_phase(TEACHING)
                    if not self._led:
                        await self._say(lines.say("resumed", self.lang))
                await self._walk()
            elif await self._lobby():
                self.started_ms = self.room.now_ms()
                await self._advance(0, 0)
                if self._led:
                    self._resting = True   # a person opens the class: her face comes when she is called
                    await self._set_phase(TEACHING)
                else:
                    await self._warm_up()
                    await self._set_phase(TEACHING)
                    await self._say(self._welcome_line())
                await self._walk()
            if self._suspended:
                await self._save_checkpoint()
                return {"class_id": self.cfg.class_id, "suspended": True}
            return await self._finish()
        finally:
            self.ended = True
            if self._pulse_task is not None:
                self._pulse_task.cancel()
            if self._warm_task is not None:
                self._warm_task.cancel()
            if self._doubt_check is not None:
                self._doubt_check.cancel()

    def _welcome_line(self) -> str:
        title = self.cfg.title or self.plan.slide_title
        return lines.say("welcome" if title else "welcome_no_title", self.lang, teacher=self.cfg.teacher_name, title=title)

    async def _lobby(self) -> bool:
        """Wait for the bell, then for the first person. False = there is no
        class to give (nobody came, or it was stopped before it began)."""
        settle_until = self.room.now_ms() + int(max(self.cfg.lobby_seconds, 0) * 1000)

        def bell_now() -> int:
            return max(settle_until, int(self.cfg.starts_at_ms or 0))

        self._starts_at_ms = bell_now()
        await self._set_phase(LOBBY)
        # The opening words are made while people gather, so the class begins on the bell.
        if not self._led:
            self._ahead(self._welcome_line())
            self._ahead(self._line_after(0, -1))
        give_up: Optional[int] = None
        while not self._stop:
            now, bell = self.room.now_ms(), bell_now()
            if self.cfg.hosted and self._led:
                # A person's class in a meeting: the AI teacher is there, in silence, from when both they and a learner
                # are, or they say so. Whoever only opens the meeting ahead of time, to look, has not used her up.
                if (self.people() > 0 or self._start_now) and any(m.present and m.assistant for m in self.members.values()):
                    await self._look_first()
                    if self._stop:
                        continue
                    if self._waiting:
                        self._waiting = False
                        await self._emit(self._control_event())
                    return True
                if not self._waiting:
                    self._waiting = True
                    await self._emit(self._control_event())
                if self.here() == 0:
                    give_up = give_up if give_up is not None else now + int(self.cfg.wait_for_people_seconds * 1000)
                    if now >= give_up:
                        self._reason = "nobody_came"
                        return False
                else:
                    give_up = None
                await self.room.sleep(0.5)
                continue
            if self._start_now and self.audience() > 0:
                # An assistant started the class (a minute early, or after
                # being waited for): one last look at the schedule, and it begins.
                await self._look_first()
                if self._stop:
                    continue
                if self._waiting:
                    self._waiting = False
                    await self._emit(self._control_event())
                return True
            if bell != self._starts_at_ms:
                # The class was moved while people waited: every countdown moves with it.
                self._starts_at_ms, give_up = bell, None
                await self._set_phase(LOBBY)
                if self._warm_task is not None and bell - now > self.cfg.face_lead_seconds * 1000:
                    # The face was brought up for the old time: put it down until the new one is near.
                    task, self._warm_task = self._warm_task, None
                    await asyncio.wait([task])
                    await self._rest()
                    self._resting = False
            if now < bell:
                left = bell - now
                # The face costs money only while it is on: it is brought up in the
                # last seconds before the bell, and only for people already waiting.
                # (Not for a class that waits to be started: nobody knows when that will be.)
                if self._warm_task is None and left <= self.cfg.face_lead_seconds * 1000 and self.audience() > 0 \
                        and not self.cfg.start_wait_seconds:
                    self._warm_task = asyncio.ensure_future(self._warm_up_now())
                await self.room.sleep(min(max(left / 1000.0, 0.05), 1.0))
                continue
            if self.audience() == 0 and self.here() > 0:
                # In a meeting, with only the people who run it there: she waits for learners as long as they do.
                give_up = None
                if not self._waiting:
                    self._waiting = True
                    await self._emit(self._control_event())
                await self.room.sleep(0.5)
                continue
            if self.audience() == 0:
                give_up = give_up if give_up is not None else now + int(self.cfg.wait_for_people_seconds * 1000)
                if now >= give_up:
                    self._reason = "nobody_came"
                    return False
                await self.room.sleep(1.0)
                continue
            # The bell has rung and someone is here. One last look at the
            # schedule: a class cancelled a moment ago is not given (and not
            # charged), one moved a moment ago waits for its new time.
            if self.cfg.start_wait_seconds > 0 and now < bell + int(self.cfg.start_wait_seconds * 1000):
                # This class is started by its assistant. Every screen says
                # so; if nobody starts it, it begins by itself in the end.
                if not self._waiting:
                    self._waiting = True
                    await self._emit(self._control_event())
                await self.room.sleep(0.5)
                continue
            await self._look_first()
            if self._stop or self.room.now_ms() < bell_now():
                continue
            # Nobody came to lead it: the AI teacher gives the class herself.
            alone, self._led = self._led, False
            if self._waiting or alone:
                self._waiting = False
                await self._emit(self._control_event())
            return True
        if self._waiting:
            self._waiting = False
        return False

    async def _look_first(self) -> None:
        hook = self.before_teaching
        if hook is None:
            return
        try:
            await asyncio.wait_for(hook(), timeout=5.0)
        except Exception:
            logger.warning("class %s: the last look before teaching failed; going on", self.cfg.class_id, exc_info=True)

    async def _back(self) -> bool:
        """This server has the class from here on. One last look at whether it
        is still to be given; then the "one moment" on every screen ends (just
        before she speaks, or because a person has the class already), what was
        asked is answered, and the class is saved again. False = it is to stop."""
        if self._coming_back:
            await self._look_first()
            self._coming_back = False
            if not self._stop:
                await self._emit(self._control_event(ending=False, handover=False))
        return not self._stop

    async def _warm_up(self) -> None:
        """The face is up (or has been given up on) when this returns. Begun
        in the lobby when people were waiting; otherwise begun here."""
        task, self._warm_task = self._warm_task, None
        if task is not None:
            await task
            return
        await self._warm_up_now()

    async def _warm_up_now(self) -> None:
        warm = getattr(self.room, "warm_up", None)
        if warm is None:
            return
        try:
            await warm()
        except Exception:
            logger.exception("class %s: the room could not warm up", self.cfg.class_id)

    async def _walk(self) -> None:
        """Teach from the cursor to the end of the lesson, saving the class
        at every step; or, while a person leads, do what she is called for."""
        self._walking = True
        try:
            while not self._stop:
                if self._led:
                    if not await self._lead():
                        return
                else:
                    await self._walk_on()
                    if not self._led:
                        if not self._stays():
                            return
                        await self._back_to_person()
        finally:
            self._walking = False

    def _stays(self) -> bool:
        """She has given the rest of a lesson that a person teaches in a meeting, to its end: their class goes on, so
        she is there for it as before, to be asked and to be called. (On her own screen the lesson's end is the class's.)"""
        return self.cfg.hosted and self.cfg.led and not (self._stop or self._suspended or self._more_to_teach())

    async def _back_to_person(self) -> None:
        """The lesson is given: the class is the person's again, and she is quiet until she is called."""
        # Said while the class is still hers: in a person's class she has no voice unless called.
        if self.audience() > 0:
            await self._say(lines.say("back_to_teacher", self.lang))
        if self._stop or self._led:
            return                         # ended meanwhile, or they took the lead back while she said it
        self._lead_on()
        self._paused, self._paused_at = False, None
        if self.phase != TEACHING:
            await self._set_phase(TEACHING)
        # Stored with the next beat: the last save has the class as hers, at the lesson's end, and a server that carried
        # it on from there would speak over the person and give the class back a second time.
        self.save_soon()
        await self._emit(self._control_event())
        await self._send_desks()

    async def _walk_on(self) -> None:
        ti, start = self._cursor
        while ti < len(self.plan.topics):
            if not await self._gate() or self._led:
                return
            if self._goto is not None:
                # An assistant chose where the lesson goes on from (also before anything was taught).
                ti, start = await self._take_goto()
                continue
            topic = self.plan.topics[ti]
            self.topic_i = ti
            await self._set_phase(TEACHING)
            # A fresh board for the topic. Carrying on mid-topic after a
            # restart, it starts with what was already on it.
            await self._board(clear=True, ops=self._ops_before(topic, start), topic=topic)
            for ci in range(start, len(topic.concepts)):
                concept = topic.concepts[ci]
                skipped = False
                moved_on = False           # the question's marks, once recorded, already saved this step as done
                if not await self._gate():
                    return
                if self._moving:
                    break
                # A video task is skipped: a room cannot be made to watch each
                # at their own pace; it stays a one-to-one activity.
                if not concept.is_media_task:
                    self._at = (ti, ci)
                    # What this step will say after its first line, and the first line of the step
                    # after it, are made while the first line is being said.
                    self._ahead(concept.narration(self.lang))
                    if concept.has_check:
                        self._ahead(self._quiz_line(concept)[0])
                    self._ahead(self._line_after(ti, ci))
                    if self._guess_line(concept):
                        await self._guess(concept)
                        if self._moving:
                            break
                    # An assistant may have this explanation said again, or skipped
                    # (its question is then skipped with it).
                    skipped = await self._explain(topic, concept)
                    if concept.has_check and not skipped and not self._moving and await self._gate():
                        moved_on = await self._quiz(concept, after=(ti, ci + 1))
                if self._suspended:
                    return                 # not saved as done: the next server teaches it again
                if self._moving:
                    break                  # the lesson leaves this topic here
                if not moved_on:
                    self.done += 1
                    if not skipped and not self._stop:      # not one the class ended in the middle of
                        self._covered.add((ti, ci))
                    await self._advance(ti, ci + 1)
                await self._emit({"type": "progress", "progress": self.progress()})
            if self._moving:
                continue                   # no summing up of a topic that was left: the top of the loop goes there
            if not await self._gate():
                return
            if self._moving:
                continue
            # Made while the topic is summed up: who is in the lead, the call for
            # questions when there are some, and the first words of the next
            # topic (after the last topic, the goodbye).
            last_topic = ti + 1 >= len(self.plan.topics)
            if not last_topic:
                self._ahead(self._leader_line())
            if self.doubts.open_count() or self.hands:
                self._ahead(lines.say("doubts_intro", self.lang))
            if not last_topic:
                self._ahead(self._line_after(ti + 1, -1))
            else:
                # In a person's class in a meeting she does not close it: she gives it back.
                self._ahead(lines.say("back_to_teacher", self.lang) if self.cfg.hosted and self.cfg.led else self._closing_line())
            self._look_at_doubts()         # the ones still waiting, while the topic is summed up
            await self._recap(topic)
            if not self._moving:
                await self._leaderboard(announce=not last_topic)
            if not self._moving:
                if last_topic:
                    # The last chance to have a question answered aloud: the ones with the model first.
                    await self.answers.settled(LAST_LOOKS_SECONDS)
                    self._look_at_doubts()
                await self._doubt_break(topic)
            if self._suspended:
                return
            if self._moving:
                continue
            ti, start = ti + 1, 0
            await self._advance(ti, 0)

    async def _take_goto(self) -> Tuple[int, int]:
        """Move the lesson to the step an assistant picked, and say so. A
        step taught a second time asks its question again, as a new one."""
        (target, step), self._goto, self._jump = self._goto or (0, 0), None, None
        topic = self.plan.topics[target]
        self.topic_i, self._at = target, (target, step)
        self.done = sum(len(t.concepts) for t in self.plan.topics[:target]) + step
        await self._advance(target, step)
        await self._emit({"type": "progress", "progress": self.progress()})
        await self._send_desks()
        self._ahead(self._line_after(target, step - 1))
        await self._say(lines.say("go_to", self.lang, title=(topic.concepts[step].title if step else "") or topic.title))
        return target, step

    def _guess_line(self, concept: sm.Concept) -> Optional[str]:
        """The quick guess asked before a concept is taught, as it is said; None when there is none."""
        prompt = concept.predict_text(self.lang, self.cfg.course_language) if self.cfg.guesses else None
        if not prompt:
            return None
        seconds = int(self.cfg.quiz_seconds.get(rounds.POLL) or rounds.DEFAULT_SECONDS[rounds.POLL])
        return f"{lines.say('poll_intro', self.lang, seconds=seconds)} {prompt}"

    def _quiz_round(self, concept: sm.Concept) -> rounds.QuizRound:
        chk = concept.check or {}
        prompt = concept.check_prompt(self.lang, self.cfg.course_language) or str(chk.get("prompt") or "")
        number = self.questions + 1
        rnd = rounds.round_from_check(chk, round_id=f"q{number}-{concept.id}", concept_id=concept.id,
                                      prompt=prompt, now_ms=self.room.now_ms(), number=number,
                                      correct_index=self._mcq_index.get(concept.id))
        override = self.cfg.quiz_seconds.get(rnd.kind)
        if override:
            rnd.closes_at_ms = rnd.opens_at_ms + int(override) * 1000
        return rnd

    def _quiz_line(self, concept: sm.Concept, rnd: Optional[rounds.QuizRound] = None) -> Tuple[str, rounds.QuizRound]:
        """A concept's question as it is read out, and the round it opens."""
        rnd = rnd or self._quiz_round(concept)
        seconds = int(round(rnd.window_ms / 1000))
        intro = "quiz_intro_open" if rnd.kind == rounds.OPEN else ("poll_intro" if rnd.kind == rounds.POLL else "quiz_intro")
        return f"{lines.say(intro, self.lang, seconds=seconds)} {rnd.prompt}", rnd

    def _first_line(self, concept: sm.Concept) -> str:
        return self._guess_line(concept) or concept.narration(self.lang)

    def _line_after(self, ti: int, ci: int) -> Optional[str]:
        """The first thing said once concept `ci` of topic `ti` is done: the
        next concept's opening, or the topic's recap. (`ci` = -1: the very
        first line of the topic.)"""
        if not 0 <= ti < len(self.plan.topics):
            return None
        topic = self.plan.topics[ti]
        for nxt in topic.concepts[ci + 1:]:
            if not nxt.is_media_task:
                return self._first_line(nxt)
        return topic.recap(self.lang, self.cfg.course_language) or lines.say("topic_done", self.lang)

    def _leader_line(self) -> Optional[str]:
        top = self.scores.top(1)
        return lines.say("leader", self.lang, name=top[0]["name"]) if top else None

    def _podium(self) -> List[Dict[str, Any]]:
        return [{"rank": rank, "name": st.name, "points": st.points}
                for rank, st in self.scores.ranked()[:3] if st.points > 0]

    def _closing_line(self) -> str:
        podium = self._podium()
        return lines.say("closing", self.lang, name=podium[0]["name"]) if podium else lines.say("closing_plain", self.lang)

    @staticmethod
    def _ops_before(topic: sm.Topic, ci: int) -> List[Dict[str, Any]]:
        return [op for c in topic.concepts[:ci] if not c.is_media_task for op in c.board_ops]

    # ── saving the class, and carrying on after a restart ────────────────────

    def _stable_state(self) -> Dict[str, Any]:
        """The place in the lesson and the marks up to it. Taken only when
        the lesson moves on a step, so a save made in the middle of a question
        never holds half of that question's marks."""
        return {"cursor": list(self._cursor), "done": self.done, "questions": self.questions,
                "marked": self.marked, "scores": self.scores.dump()}

    def checkpoint(self) -> Dict[str, Any]:
        """Everything another server needs to carry this class on."""
        now = self.room.now_ms()
        members = [{"identity": m.identity, "name": m.name, "staff": m.staff, "assistant": m.assistant,
                    "joined_ms": m.joined_ms, "excused": m.excused, "n": m.n,
                    "seen_ms": m.seen_ms + (max(now - m._since_ms, 0) if m.present else 0)}
                   for m in self.members.values()]
        out = {"v": 1, "plan_id": self.plan.plan_id, "plan_version": self.plan.version, **self._stable,
               "started_ms": self.started_ms, "mcq_index": dict(self._mcq_index), "doubts": self.doubts.dump(),
               "answers": self.answers.dump(),
               "live_ms": self._live_ms + (max(now - self._live_since_ms, 0) if self._live_since_ms is not None else 0),
               "covered": sorted(list(c) for c in self._covered), "led": self._led, "led_set": self.cfg.led, "solo": self._solo,
               "members": members, "hands": list(self.hands), "seq": self._seq, "saved_ms": now}
        if self._ending is not None:
            # Every screen was told the class is over and the ending could not
            # be stored yet: whoever picks the class up stores it, and teaches
            # nothing more.
            out["ending"] = {"reason": self._ending, "summary": self._ending_summary}
        return out

    async def _advance(self, ti: int, ci: int) -> None:
        """The lesson has moved on a step: from here another server would carry on."""
        self._cursor = (ti, ci)
        self._stable = self._stable_state()
        await self._save_checkpoint()

    def save_soon(self) -> None:
        """The next beat saves, however short a time ago the last save was."""
        self._dirty, self._last_save_ms = True, self.room.now_ms() - CHECKPOINT_EVERY_MS

    async def _save_checkpoint(self) -> bool:
        self._dirty = False
        self._last_save_ms = self.room.now_ms()
        if self.store is None:
            return True
        async with self._save_lock:
            try:
                await self.store.save_checkpoint(self.cfg.class_id, self.checkpoint())
                return True
            except Exception:
                logger.exception("class %s: saving the class state failed", self.cfg.class_id)
                return False

    def _restore(self, state: Dict[str, Any]) -> None:
        if not isinstance(state, dict) or state.get("v") != 1:
            logger.warning("class %s: unreadable saved state; starting afresh", self.cfg.class_id)
            return
        same_plan = state.get("plan_id") == self.plan.plan_id and state.get("plan_version") == self.plan.version
        self.scores = Scoreboard.restore(state.get("scores"))
        self.doubts = DoubtBoard.restore(state.get("doubts"))
        self.answers.restore(state.get("answers"), same_plan=same_plan)
        for row in state.get("members") or []:
            if isinstance(row, dict) and row.get("identity"):
                # absent until the room says they are here
                self.members[str(row["identity"])] = Member(
                    identity=str(row["identity"]), name=str(row.get("name") or "Learner"), present=False,
                    staff=bool(row.get("staff")), assistant=bool(row.get("assistant", row.get("staff"))),
                    joined_ms=_as_int(row.get("joined_ms")), excused=bool(row.get("excused")), n=_as_int(row.get("n")),
                    seen_ms=_as_int(row.get("seen_ms")))
        self.hands = [h for h in (state.get("hands") or []) if isinstance(h, str)]
        self.done, self.questions = _as_int(state.get("done")), _as_int(state.get("questions"))
        self.marked = _as_int(state.get("marked", self.questions))
        self._solo = state.get("solo") is True
        self._seq = _as_int(state.get("seq")) + SEQ_JUMP
        self._live_ms = _as_int(state.get("live_ms"))
        # Whoever led it when it was saved, not who was to lead it (unless that was set anew before it began).
        self._led, chosen = False, self.cfg.led
        if state.get("led", chosen) if state.get("led_set", chosen) == chosen else chosen:
            self._lead_on()
        if same_plan:
            self._covered = {(c[0], c[1]) for c in (state.get("covered") or [])
                             if isinstance(c, (list, tuple)) and len(c) == 2 and all(isinstance(x, int) for x in c)}
            if not isinstance(state.get("answers"), dict):
                for place in sorted(self._covered):      # begun by a server that kept no notes of what was taught
                    self.answers.note("step", place)
        ending = state.get("ending")
        if isinstance(ending, dict) and isinstance(ending.get("reason"), str) and ending["reason"]:
            self._ending = ending["reason"]
            self._ending_summary = ending["summary"] if isinstance(ending.get("summary"), dict) else None
        if same_plan and isinstance(state.get("mcq_index"), dict):
            self._mcq_index = {str(k): (v if isinstance(v, int) and not isinstance(v, bool) else None)
                               for k, v in state["mcq_index"].items()}
            self._answers_resolved = True
        started = state.get("started_ms")
        if not isinstance(started, int) or isinstance(started, bool):
            return                         # it had not begun: the lobby again
        self.started_ms, self._resumed, self._coming_back = started, True, True
        cur = state.get("cursor")
        ti, ci = (cur if isinstance(cur, (list, tuple)) and len(cur) == 2 else (0, 0))
        ti = min(max(_as_int(ti), 0), len(self.plan.topics))
        ci = min(max(_as_int(ci), 0), len(self.plan.topics[ti].concepts)) if ti < len(self.plan.topics) else 0
        if not same_plan:
            # Whoever starts the conductor is expected to load the very lesson
            # the class began with. If it still differs, keep the place (asking
            # nothing twice) rather than start the topic again.
            logger.warning("class %s: carrying on with a different lesson version", self.cfg.class_id)
        self._cursor = (ti, ci)
        self._at = (ti, ci - 1) if ci > 0 else None
        self.topic_i = min(ti, max(len(self.plan.topics) - 1, 0))
        # What a device is told if it asks before she speaks again: the lesson
        # as it stood (not the lobby), with the board of the topic so far.
        self.phase = TEACHING
        if ti < len(self.plan.topics):
            topic = self.plan.topics[ti]
            self._board_topic_id, self._board_ops = topic.id, self._ops_before(topic, ci)

    async def _resolve_answers(self) -> None:
        """Before the bell: find the right option of every multiple-choice
        check, so marking in class is instant. The model is asked only for
        the ones the plan leaves unclear, once per class."""
        for topic in self.plan.topics:
            for c in topic.concepts:
                chk = c.check or {}
                if not c.has_check or chk.get("type") != rounds.MCQ:
                    continue
                options = [str(o) for o in (chk.get("options") or []) if str(o or "").strip()]
                idx = scoring.resolve_mcq_answer({**chk, "options": options})
                if idx is None and self.brain is not None and len(options) >= 2:
                    got = await self._ask_brain(self.brain.resolve_mcq(
                        prompt=str(chk.get("prompt") or ""), options=options, expected=str(chk.get("expected") or "")))
                    if isinstance(got, int) and not isinstance(got, bool) and 0 <= got < len(options):
                        idx = got
                self._mcq_index[c.id] = idx
        self._answers_resolved = True

    async def _teach(self, topic: sm.Topic, concept: sm.Concept, *, again: bool = False) -> None:
        """`again` = said a second time: what it drew is already on the board."""
        if not again:
            if self._at is not None:
                self.answers.note("step", self._at)
            await self._board(clear=False, ops=list(concept.board_ops), topic=topic, concept_id=concept.id)
        await self._say(concept.narration(self.lang), concept_id=concept.id)

    async def _put(self, line: str, rnd: rounds.QuizRound, *, whatever: bool = False) -> bool:
        """Read a question out and open it. From its first word nothing that
        could help with it is told to anybody (`answers.quiet`). False = it
        was not asked, or was stopped before its bell. `whatever` = also when
        the lesson is to leave this place meanwhile."""
        self._putting += 1
        try:
            await self._say(line)
            if self._stop or (self._leaving() and not whatever):
                return False
            return await self._open_round(rnd)
        finally:
            self._putting -= 1

    async def _open_round(self, rnd: rounds.QuizRound) -> bool:
        """Start the clock (after the question has been read out, so reading
        time is not answering time) and wait for the bell. False when the
        class stopped before the bell: the round then counts for no one."""
        now = self.room.now_ms()
        window = rnd.closes_at_ms - rnd.opens_at_ms
        rnd.opens_at_ms, rnd.closes_at_ms = now, now + window
        self.round = rnd
        self.last_reveal = None
        await self._set_phase(QUIZ)
        await self._emit({"type": "quiz_open", **rnd.public(now)})
        last_sent, last_at = -1, now
        cut_short = False
        while self.room.now_ms() < rnd.closes_at_ms:
            if self._stop:
                cut_short = True
                break
            await self.room.sleep(TICK_SECONDS)
            here = self.learners_present()
            if here and all(m.identity in rnd.answers for m in here):
                break                      # everyone here has answered (someone who answered and left does not count for them)
            n, t = len(rnd.answers), self.room.now_ms()
            if n != last_sent and t - last_at >= PROGRESS_EVERY_MS:
                last_sent, last_at = n, t
                await self._emit({"type": "quiz_progress", "round_id": rnd.round_id, "answered": n,
                                  "people": max(len(here), n)})
        if not cut_short and self.room.now_ms() >= rnd.closes_at_ms:
            await self.room.sleep(rounds.GRACE_MS / 1000.0)    # taps already on their way
        rnd.closed = True
        if not cut_short:
            for m in self.learners_present():
                if m.identity not in rnd.answers and m._since_ms <= now and not m.asks_in:
                    m.missed += 1          # they were in the class all the while it was open
        await self._emit({"type": "quiz_close", "round_id": rnd.round_id, "void": cut_short})
        return not cut_short

    async def _guess(self, concept: sm.Concept) -> None:
        """The compiled 'predict' question as a quick, unmarked guess."""
        prompt = concept.predict_text(self.lang, self.cfg.course_language) or ""
        seconds = int(self.cfg.quiz_seconds.get(rounds.POLL) or rounds.DEFAULT_SECONDS[rounds.POLL])
        now = self.room.now_ms()
        rnd = rounds.QuizRound(round_id=f"g-{concept.id}", kind=rounds.OPEN, prompt=prompt, options=[],
                               concept_id=None, opens_at_ms=now, closes_at_ms=now + seconds * 1000, number=0)
        self._ahead(lines.say("poll_done", self.lang))
        if not await self._put(self._guess_line(concept) or prompt, rnd):
            self.round = None
            return
        for a in rnd.answers.values():
            a.gained = scoring.PARTICIPATION_POINTS
            self.scores.record(a.identity, correct=None, gained=a.gained, concept_id=None)
        self.round = None
        await self._emit({"type": "quiz_reveal", "round_id": rnd.round_id, "kind": "guess", "answered": len(rnd.answers),
                          "people": self.people(), "counts": [], "correct_index": None, "correct_text": None,
                          "percent_correct": None, "fastest": None})
        await self._private_results(rnd, concept=None, graded=False)
        await self._set_phase(TEACHING)
        await self._say(lines.say("poll_done", self.lang))

    async def _quiz(self, concept: sm.Concept, *, after: Optional[Tuple[int, int]] = None) -> bool:
        """Ask a concept's question, mark it and show the result. `after` =
        the step of the lesson that follows this concept. True when the marks
        were recorded and the class was saved as past this concept (so a
        server that carries the class on never asks it again once the answer
        has been shown)."""
        chk = concept.check or {}
        line, rnd = self._quiz_line(concept)
        number = rnd.number
        if not await self._put(line, rnd):
            # The class was ended, or is moving to another server, before the
            # bell: the question counts for no one, and nobody is marked as
            # having missed it.
            self.round = None
            return False
        self.questions = number

        # mark
        open_scores: Optional[Dict[str, float]] = None
        readable: set = set()
        if rnd.kind == rounds.OPEN and rnd.answers and self.brain is not None and (rnd.expected or chk.get("rubric")):
            marks = await self._grade_open(rnd, chk)
            if marks is not None:
                open_scores, readable = marks
        rnd.grade(open_scores=open_scores, pass_threshold=float(chk.get("pass_threshold") or 0.7))
        graded = any(a.correct is not None for a in rnd.answers.values()) or (
            rnd.kind == rounds.MCQ and rnd.correct_index is not None) or rnd.kind == rounds.NUMERIC

        # points
        for a in rnd.answers.values():
            st = self.scores.ensure(a.identity)
            if a.correct is None:
                a.gained = scoring.PARTICIPATION_POINTS
            else:
                a.gained = scoring.points_for(correct=bool(a.correct), elapsed_ms=a.at_ms, window_ms=rnd.window_ms,
                                              streak_before=st.streak, speed=rnd.kind != rounds.OPEN)
            self.scores.record(a.identity, correct=a.correct, gained=a.gained, concept_id=concept.id)
        if graded:
            self.marked += 1
            for m in self.learners_present():
                if m.identity not in rnd.answers:
                    self.scores.missed(m.identity, concept.id)

        result = rnd.result(people=self.people())
        fastest_name = None
        if result.fastest:
            st = self.scores.get(result.fastest["identity"])
            fastest_name = st.name if st else None
        self.round = None
        # The marks are in: from here the class is past this concept. Saved
        # now, before anyone is shown the answer; the reveal does not wait for
        # the database.
        saving: Optional["asyncio.Future"] = None
        if after is not None:
            self.done += 1
            self._covered.add((after[0], after[1] - 1))
            self._cursor = after
            self._stable = self._stable_state()
        saving = asyncio.ensure_future(self._save_marks(rnd, result, graded, step=after is not None))
        self.last_reveal = {
            "type": "quiz_reveal", "round_id": rnd.round_id, "kind": rnd.kind, "answered": result.answered,
            "people": result.people, "counts": result.counts, "correct_index": result.correct_index,
            "correct_text": result.correct_text, "percent_correct": result.percent_correct if graded else None,
            "fastest": {"name": fastest_name, "ms": result.fastest["ms"]} if fastest_name else None,
        }
        await self._set_phase(REVEAL)
        await self._emit(dict(self.last_reveal))
        self.answers.over(prompt=rnd.prompt, options=rnd.options, right=result.correct_text)
        await self._private_results(rnd, concept=concept, graded=graded)
        await self._emit({"type": "leaderboard", "top": self.scores.top(self.cfg.leaderboard_top), "people": self.people()})

        # the teacher reacts to the room, not to a person
        answer = result.correct_text or ""
        if rnd.kind == rounds.POLL or not answer:
            say = lines.say("reveal_poll", self.lang)
        elif rnd.kind == rounds.OPEN:
            say = lines.say("reveal_open_graded" if graded else "reveal_open", self.lang,
                            percent=result.percent_correct, answer=answer)
            best = self._highlight(rnd, open_scores, readable)
            if best:
                say = f"{_closed(lines.say('highlight', self.lang, name=best[0], text=best[1]))} {say}"
        else:
            key = lines.reveal_key(result.percent_correct, result.answered)
            if key == "reveal_low" and not concept.hint_for(self.lang, self.cfg.course_language):
                key = "reveal_mid"         # nothing compiled to go over it with: do not promise to
            say = lines.say(key, self.lang, percent=result.percent_correct, answer=answer)
            wrong = result.top_wrong_index
            if wrong is not None and result.percent_correct < lines.HIGH_BAND and result.counts[wrong] >= max(2, result.answered // 4):
                say = f"{say} {lines.say('common_wrong', self.lang, wrong=rnd.options[wrong])}"
            if fastest_name and result.percent_correct >= lines.LOW_BAND:
                say = f"{say} {lines.say('fastest', self.lang, name=fastest_name)}"
        await self._say(say)
        if graded and result.answered > 0 and result.percent_correct < self.cfg.reteach_below:
            # Go over it once more for the room, then move on (the one-to-one
            # tutor loops up to twice per learner; a class does it once).
            hint = concept.hint_for(self.lang, self.cfg.course_language)
            if hint:
                await self._say(hint)
        await self.room.sleep(self.cfg.reveal_pause_seconds)
        await saving
        await self._set_phase(TEACHING)
        return after is not None

    async def _save_marks(self, rnd: rounds.QuizRound, result: rounds.RoundResult, graded: bool, *, step: bool) -> None:
        await self._save_round(rnd, result, graded)
        if step:
            await self._save_checkpoint()

    async def _grade_open(self, rnd: rounds.QuizRound,
                          chk: Dict[str, Any]) -> Optional[Tuple[Dict[str, float], set]]:
        """Open answers go to the model in batches of the whole room's
        answers, not one call per learner: all the batches at once, and a
        batch that fails or comes back incomplete once more. Returns
        (score per seat, the seats whose answer may be read out), or None
        when any batch could not be marked: the same answer must never earn
        full marks in one half of the room and taking-part points in the
        other, so the whole question then stays unmarked."""
        items = [(a.identity, a.text or "") for a in rnd.answers.values()]
        batches = [items[i:i + OPEN_GRADE_BATCH] for i in range(0, len(items), OPEN_GRADE_BATCH)]

        async def mark(batch: List[Tuple[str, str]]) -> Optional[Tuple[Dict[str, float], Optional[str]]]:
            for _try in (1, 2):
                got = await self._ask_brain(self.brain.grade_open(
                    prompt=rnd.prompt, expected=rnd.expected or "", rubric=str(chk.get("rubric") or ""),
                    answers=batch, lang=self.lang))
                raw = got.get("scores") if isinstance(got, dict) else None
                scores = {identity: min(max(float(raw[identity]), 0.0), 1.0) for identity, _ in batch
                          if isinstance(raw, dict) and isinstance(raw.get(identity), (int, float))
                          and not isinstance(raw.get(identity), bool)}
                if len(scores) == len(batch):
                    read = got.get("read")
                    return scores, (read if isinstance(read, str) and read in scores else None)
                if self._stop:
                    break
            return None

        marked = await asyncio.gather(*(mark(b) for b in batches))
        if not marked or any(m is None for m in marked):
            return None
        scores: Dict[str, float] = {}
        readable: set = set()
        for got, read in marked:               # type: ignore[misc]
            scores.update(got)
            if read is not None:
                readable.add(read)
        return scores, readable

    def _highlight(self, rnd: rounds.QuizRound, open_scores: Optional[Dict[str, float]],
                   readable: Optional[set] = None) -> Optional[Tuple[str, str]]:
        """The best short open answer, to read out by first name: only one
        the marker itself found fit to be read to the class as written."""
        if not open_scores or not readable:
            return None
        best = None
        for a in rnd.answers.values():
            s = open_scores.get(a.identity)
            if a.identity not in readable or doubts_mod.private_detail(a.text):
                continue
            if s is None or s < 0.85 or not a.text or len(a.text) > HIGHLIGHT_MAX_CHARS:
                continue
            if best is None or (s, -a.at_ms) > (best[0], -best[1].at_ms):
                best = (s, a)
        if best is None:
            return None
        st = self.scores.get(best[1].identity)
        return (st.name if st else "Someone", best[1].text or "")

    async def _private_results(self, rnd: rounds.QuizRound, *, concept: Optional[sm.Concept], graded: bool) -> None:
        """Each learner's own outcome: right or wrong, points, rank, and for
        a miss the hint compiled for that question. No model call."""
        ranks = {st.identity: rank for rank, st in self.scores.ranked()}
        hint = concept.hint_for(self.lang, self.cfg.course_language) if (concept is not None and graded) else None
        for m in self.learners_present():
            a = rnd.answers.get(m.identity)
            missed = a is None or a.correct is False
            await self._send(m.identity, {
                "type": "quiz_result", "round_id": rnd.round_id, "answered": a is not None,
                "correct": a.correct if a else None, "gained": a.gained if a else 0,
                "hint": hint if (graded and missed) else None, "you": self._you(m.identity, ranks),
            })

    async def _recap(self, topic: sm.Topic) -> None:
        if self._stop:
            return
        await self._set_phase(RECAP)
        await self._board(clear=False, ops=list(topic.summary_ops), topic=topic)
        await self._say(topic.recap(self.lang, self.cfg.course_language) or lines.say("topic_done", self.lang))

    async def _leaderboard(self, *, announce: bool) -> None:
        top = self.scores.top(self.cfg.leaderboard_top)
        await self._emit({"type": "leaderboard", "top": top, "people": self.people(), "show": True})
        if announce and top and not self._stop:
            await self._say(self._leader_line())

    async def _doubt_break(self, topic: sm.Topic) -> None:
        """Answer the room's top doubts once, for everyone; and give the
        floor to one raised hand. Only doubts already found fit for the room
        are taken. The teacher says each one back in her own words, never
        the learner's, and what she is about to say is looked at once more
        before she says it."""
        if self._stop:
            return
        check = self._doubt_check
        if check is not None and not check.done():
            await asyncio.wait([check])    # a look gives up by itself after CHECK_TIMEOUT_SECONDS
        hand = next((h for h in self.hands if (m := self.members.get(h)) and m.present), None)
        per = self.cfg.doubts_per_break
        top = self.doubts.top(per)
        # Doubts were sent that nobody could look at (the model is away): the
        # room is not shown them, and she says so honestly. They are kept with
        # the class for the human teacher.
        unseen = self.doubts.waiting_count() > 0
        if not top and hand is None and not unseen:
            return
        await self._set_phase(DOUBTS)
        notes = " ".join(c.narration(self.lang) for c in topic.concepts)[:4000]
        ahead: Optional["asyncio.Future"] = None
        if top and hand is None:
            # Thought out while the intro is said, so she does not fall silent after it.
            ahead = asyncio.ensure_future(self._answers_for(top, topic, notes))
        if top or hand is not None:
            await self._say(lines.say("doubts_intro", self.lang))
        if hand is not None:
            asked = await self._give_floor(hand)
            top = self.doubts.top(per, with_floor=True)
            unseen = unseen or (asked is not None and asked not in top)      # it is for a person: she says it was noted
        if self._stop or self._leaving():
            if ahead is not None:
                ahead.cancel()
            return
        if not top:
            if unseen:
                await self._say(lines.say("doubt_noted", self.lang))
            return
        answers = await (ahead if ahead is not None else self._answers_for(top, topic, notes))
        said = 0
        for i, d in enumerate(top):
            if self._stop or self._leaving():
                break
            if d.answered or d.removed or d.again:
                continue                   # an assistant was quicker (and it may be "still not clear" since: that is a person's)
            ans = answers[i] if answers is not None else None
            asked_aloud = d.checked is None        # from the floor: not looked at before now
            if ans is None:
                if asked_aloud:
                    d.pinned = False               # still to be looked at, with the others: it may come from somebody in trouble
                if answers is not None:
                    # The teacher passed on this one (off the lesson, not a
                    # question, or not fit to say): it is not read out, and
                    # stays for the human teacher.
                    self.doubts.mark_passed([d.id])
                if asked_aloud or d.passed:
                    await self.answers.tell(d)
                continue
            question, answer = ans
            d.checked = True
            said += 1
            await self._emit({"type": "doubt_answer", "id": d.id, "question": question, "by": d.by_name, "text": answer})
            await self._say(f"{_closed(lines.say('doubt_asks', self.lang, name=d.by_name, text=question))} {answer}")
            if d.answered or d.again:
                continue                   # meanwhile an assistant wrote to whoever asked: that stands
            self.doubts.mark_answered([d.id])
            d.answer, d.answer_by, d.done_ms = answer, "aloud", self.room.now_ms()
            self.answers.note("replied", question=question, answer=answer)
            await self.answers.tell(d)
        self._dirty = True
        self._look_at_doubts()
        if not said and not self._stop and not self._leaving():
            # No answer available: say so honestly and keep the doubts open
            # for the human teacher (they are stored with the class).
            await self._say(lines.say("doubt_noted", self.lang))
        await self._emit_doubts()

    async def _answers_for(self, top: List[Any], topic: sm.Topic,
                           notes: str) -> Optional[List[Optional[Tuple[str, str]]]]:
        """For each doubt: (the question in the teacher's words, her answer),
        or None for one she passes on. None for the whole list when the model
        could not be asked: nothing is said then, and nothing is passed on.

        Nothing comes back from here that was not looked at twice: a doubt
        is answered only as the model said it back (the learner's own words
        are never used), and question and answer together are checked once
        more before they are spoken."""
        if self.brain is None or not top:
            return None
        got = await self._ask_brain(self.brain.answer_doubts(
            doubts=[d.text for d in top], lesson_title=self.cfg.title or self.plan.slide_title,
            topic_title=topic.title, notes=notes, lang=self.lang))
        if not isinstance(got, list) or len(got) != len(top):
            return None
        out: List[Optional[Tuple[str, str]]] = [None] * len(top)
        to_say: List[Tuple[int, str]] = []
        for i, ans in enumerate(got):
            question = ans.get("q") if isinstance(ans, dict) else None
            answer = ans.get("a") if isinstance(ans, dict) else None
            if not (isinstance(question, str) and question.strip() and isinstance(answer, str) and answer.strip()):
                continue
            question, answer = question.strip(), answer.strip()
            if doubts_mod.private_detail(question) or doubts_mod.private_detail(answer):
                continue
            out[i] = (question, answer)
            to_say.append((i, f"{question} {answer}"))
        if not to_say:
            return out
        check, verdicts = getattr(self.brain, "check_texts", None), None
        if check is not None:
            try:
                verdicts = await asyncio.wait_for(
                    check(texts=[t for _i, t in to_say], kind="answer",
                          lesson_title=self.cfg.title or self.plan.slide_title, lang=self.lang),
                    timeout=CHECK_TIMEOUT_SECONDS)
            except Exception:
                logger.warning("class %s: the answers could not be looked at", self.cfg.class_id, exc_info=True)
        if not isinstance(verdicts, list) or len(verdicts) != len(to_say):
            return None                    # not looked at: not said
        for (i, _t), ok in zip(to_say, verdicts):
            if ok is not True:
                out[i] = None
        return out

    async def _give_floor(self, identity: str) -> Optional[Doubt]:
        """One learner at a time speaks to the teacher. Their device turns
        the speech into text (`floor_say`). Classmates do not hear the
        learner and are not shown what was said: they hear the question as
        the teacher says it back, and her answer."""
        m = self.members.get(identity)
        if m is None:
            return None
        name = self.to_class(m)
        self._floor, self._floor_text, self._floor_reply = identity, None, False
        if identity in self.hands:
            self.hands.remove(identity)
        await self._emit({"type": "floor", "state": "given", "name": name})
        await self._send(identity, {"type": "floor_yours", "seconds": int(self.cfg.floor_wait_seconds)})
        await self._say(lines.say("floor_given", self.lang, name=name))
        deadline = self.room.now_ms() + int(self.cfg.floor_wait_seconds * 1000)
        while self._floor_text is None and self.room.now_ms() < deadline and not self._stop:
            await self.room.sleep(TICK_SECONDS)
        text_, self._floor = (self._floor_text or "").strip(), None
        self._floor_text = None
        await self._emit({"type": "floor", "state": "done", "name": name})
        if not text_:
            await self._say(lines.say("floor_timeout", self.lang, name=name))
            return None
        # pinned: the question asked aloud is answered first
        return await self.answers.take(m, {"text": text_, "reply": self._floor_reply}, self.room.now_ms(), floor=True)

    async def _save_round(self, rnd: rounds.QuizRound, result: rounds.RoundResult, graded: bool) -> None:
        if self.store is None:
            return
        try:
            await self.store.save_round(self.cfg.class_id, {
                "round_id": rnd.round_id, "number": rnd.number, "kind": rnd.kind, "concept_id": rnd.concept_id,
                "prompt": rnd.prompt, "options": rnd.options, "correct_index": result.correct_index,
                "correct_text": result.correct_text, "graded": graded, "people": result.people,
                "answered": result.answered, "correct": result.correct, "counts": result.counts,
                "opened_ms": rnd.opens_at_ms, "closed_ms": rnd.closes_at_ms,
                "answers": [{"identity": a.identity, "at_ms": a.at_ms, "choice": a.choice, "text": a.text,
                             "spoken": a.spoken, "correct": a.correct, "gained": a.gained}
                            for a in rnd.answers.values()],
            })
        except Exception:
            logger.exception("class %s: saving round %s failed", self.cfg.class_id, rnd.round_id)

    def _concept_titles(self) -> Dict[str, str]:
        return {c.id: c.title for t in self.plan.topics for c in t.concepts}

    async def _finish(self) -> Dict[str, Any]:
        self.answers.end()
        self._standing = True              # nobody is taught any more: these seconds are not charged
        try:
            await self.answers.last_look()
        except Exception:
            logger.exception("class %s: the last questions could not be looked at", self.cfg.class_id)
        finally:
            self._standing = False
        now = self.room.now_ms()
        titles = self._concept_titles()
        ranked = self.scores.ranked()
        podium = self._podium()
        self.round = None
        reason = self._reason or ("completed" if self.done >= self.plan.total_concepts else "stopped")
        doubts = self.doubts.kept()
        await self.watch.end()
        await self._set_phase(ENDED)
        # `given`: whether any of it was taught. A screen says "did not take place" only when none was.
        await self._emit({"type": "ended", "podium": podium, "people": self.people(), "questions": self.marked,
                          "reason": reason, "given": self.started_ms is not None})
        learners: List[Dict[str, Any]] = []
        for rank, st in ranked:
            m = self.members.get(st.identity)
            seen = (m.seen_ms + (max(now - m._since_ms, 0) if m.present else 0)) if m else 0
            report = {"identity": st.identity, "name": m.name if m else st.name, "points": st.points, "rank": rank,
                      "of": len(ranked), "correct": st.correct, "answered": st.answered, "questions": self.marked,
                      "best_streak": st.best_streak, "weak": [{"concept_id": cid, "title": titles.get(cid, "")} for cid in st.weak],
                      "present_ms": seen, "joined_ms": m.joined_ms if m else None,
                      # What the class knew them by, for a report whose reader is not to have their names.
                      **({"label": self.to_class(m)} if m is not None and self.names_hidden else {})}
            learners.append(report)
            if m is not None and m.present:
                await self._send(st.identity, {"type": "report", **{k: v for k, v in report.items() if k != "identity"},
                                               "asked": asked_by(doubts, st.identity)})
        summary = {
            "class_id": self.cfg.class_id, "plan_id": self.plan.plan_id, "slide_id": self.plan.slide_id,
            "started_ms": self.started_ms, "ended_ms": now, "language": self.lang,
            "completed": self.done >= self.plan.total_concepts, "reason": reason, "progress": self.progress(),
            "topics": self._topics_given(), "live_ms": self._live_ms,
            "questions": self.marked, "attended": len(learners), "podium": podium, "learners": learners,
            "doubts": doubts,
        }
        self._ending, self._ending_summary = reason, summary
        # Stored before the goodbye is said: once a screen has been told the
        # class is over, its report can be fetched, and a server that stops
        # during the goodbye leaves nothing for another to finish.
        stored = await self._store_ending(summary, waits=())
        # Nobody to say goodbye to in an empty room. (A class that was ended,
        # by staff or because it was called off, says nothing either: `_say`
        # is silent once the class has been told to stop. Its screens say why.)
        # Nor in a meeting a person leads: the goodbye there is theirs.
        if self.audience() > 0 and not (self.cfg.hosted and self._led):
            await self._say(self._closing_line())
        if not stored:
            await self._store_ending(summary, waits=SAVE_FINAL_RETRY_SECONDS)
        return summary

    async def _finish_carried(self) -> Dict[str, Any]:
        """The server that had this class told every screen it was over and
        could not store the ending. Store it now, as that server left it,
        and teach nothing more."""
        self._reason, self._stop, self._coming_back, self.carried_ending = self._ending, True, False, True
        summary = self._ending_summary
        if summary is None:
            return await self._finish()
        self.round = None
        await self._set_phase(ENDED)
        await self._emit({"type": "ended", "podium": summary.get("podium") or [], "people": self.people(),
                          "questions": summary.get("questions"), "reason": summary.get("reason"),
                          "given": summary.get("started_ms") is not None})
        await self._store_ending(summary, waits=SAVE_FINAL_RETRY_SECONDS)
        return summary

    async def _store_ending(self, summary: Dict[str, Any], *, waits: Tuple[float, ...]) -> bool:
        """Store the ending; when that fails, try again after each of
        `waits`. A class every screen was told is over must not stay "live":
        another server would take it, teach on and charge. Between tries the
        class is saved as ending, so whoever does pick it up stores the
        ending rather than teaching."""
        if self.store is None:
            self.final_saved = True
            return True
        for wait in (0.0, *waits):
            if wait:
                await self._save_checkpoint()
                await self.room.sleep(wait)
            async with self._save_lock:
                try:
                    await self.store.save_final(self.cfg.class_id, summary)
                    self.final_saved = True
                    return True
                except Exception:
                    logger.exception("class %s: saving the summary failed", self.cfg.class_id)
        return False


def _as_int(value: Any) -> int:
    return value if isinstance(value, int) and not isinstance(value, bool) else 0


def _closed(sentence: str) -> str:
    """A learner's words read out inside a line: end them like a sentence, so
    the next sentence does not run on from them."""
    sentence = sentence.rstrip()
    return sentence if sentence[-1:] in ".!?।" else sentence + "."


def wall_clock_ms() -> int:
    return int(time.time() * 1000)
