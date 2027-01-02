"""What the class engine needs from the outside world.

The engine holds no socket, model or database of its own. A real class plugs
in the LiveKit room, the model and the database; the tests plug in fakes with
a virtual clock, so a 40-minute class runs in milliseconds.
"""
from __future__ import annotations

from typing import Any, Dict, List, Optional, Protocol, Tuple


class VoiceDown(RuntimeError):
    """Raised by `RoomPort.speak`: this piece of the line could not be spoken
    (no sound could be made, or it did not come in time). Its caption is on
    every screen; the engine leaves time to read it and goes on."""


class RoomPort(Protocol):
    """The class room: a clock, a way to tell learners things, and the
    teacher's voice (and face) heard by everyone."""

    def now_ms(self) -> int:
        """Server time in milliseconds. The only clock the class uses."""

    async def sleep(self, seconds: float) -> None:
        ...

    async def broadcast(self, event: Dict[str, Any]) -> None:
        """Send one timeline event to every learner."""

    async def send(self, identity: str, event: Dict[str, Any]) -> None:
        """Send a private event to one learner (their own result, report)."""

    async def speak(self, text_: str, *, lang: str) -> None:
        """Say a line to the whole room. Returns when it has been heard.
        Raises `VoiceDown` (or anything else) when it could not be said; it
        must not keep the class waiting long for a voice that is not coming."""

    async def warm_up(self) -> None:
        """The teacher is about to speak (the bell is seconds away and people
        are waiting, or it has rung and the first person has come in): bring
        up whatever costs money only while it is on (the face). Returns when
        it is up, or has been given up on. Optional: the engine calls it
        before the first line, and again after a `rest`."""

    async def rest(self) -> None:
        """Nobody has been in the room for a while: put down whatever costs
        money only while it is on (the face). The class itself waits;
        `warm_up` is called again when someone is back. Optional."""

    async def prepare(self, segments: List[str], *, lang: str) -> None:
        """The line about to be said, as the pieces `speak` will be called
        with, in order. A room that has this makes the voice for the whole
        line, says it without a gap between the pieces, and returns when the
        first piece is about to be heard. Optional."""

    def make_ahead(self, segments: List[str], *, lang: str) -> None:
        """A line that will be said soon, as the pieces `speak` will be called
        with: make its voice now, in the background, so the line begins
        without a wait when its turn comes. Nothing is played. Optional."""

    async def allow_voice(self, identity: str, on: bool) -> bool:
        """Let one learner's seat send its microphone to the room, or no
        longer. True = done. Optional: without it no learner can be given a
        turn to speak to the class."""

    def look_pass(self, look_id: str, identity: str, *, sends: bool) -> str:
        """A pass for the room of one look (see `watch.py`), where an assistant
        sees one learner: the learner `sends` their camera, the assistant
        watches. Optional: without it no learner's camera can be opened."""

    async def close_look(self, look_id: str) -> None:
        """Shut that room, and put out whoever is still in it. Optional."""

    async def hush(self) -> None:
        """Stop the voice at once (the class is ending or moving to another
        server); a `speak` that is waiting returns. Optional."""


class BrainPort(Protocol):
    """The model, called once per class moment, never once per learner.
    Every method may fail or time out; the engine always has a fallback."""

    async def resolve_mcq(self, *, prompt: str, options: List[str], expected: str) -> Optional[int]:
        """Index of the right option when the compiled plan left it unclear."""

    async def grade_open(self, *, prompt: str, expected: str, rubric: str, answers: List[Tuple[str, str]],
                         lang: str) -> Dict[str, Any]:
        """answers = [(identity, text)] -> {"scores": {identity: 0..1},
        "read": identity or None}. `read` names the one answer of this batch
        that may be read out to the class as it was written (right, short,
        nothing but an answer); None when there is none or the marker is not
        sure. An identity missing from `scores` could not be marked."""

    async def check_texts(self, *, texts: List[str], kind: str, lesson_title: str,
                          lang: str) -> Optional[List[Any]]:
        """May each text be put in front of the whole class? One True or
        False per text, in order; None when no verdict could be had (the
        engine then shows and says nothing). kind "question": what learners
        typed as doubts; "care" stands for one that may come from a learner
        in trouble. kind "answer": what the teacher is about to say.
        Optional: without it no doubt is shown or answered."""

    async def answer_doubts(self, *, doubts: List[str], lesson_title: str, topic_title: str, notes: str,
                            lang: str) -> Optional[List[Optional[Dict[str, str]]]]:
        """One entry per doubt, in the same order: {"q": the question said
        back in the teacher's own words, "a": her short spoken answer}, or
        None for a doubt she passes on. None for the whole list when the
        reply could not be matched to the doubts. The engine says `q`,
        never the learner's own words."""

    async def suggest(self, *, heard: str, lesson_title: str, steps: List[str], before: List[str], explain: bool,
                      lang: str) -> List[Dict[str, Any]]:
        """What the class could be given next, from what the person teaching
        it has just said: a quick question, a short explanation, or one of
        the prepared `steps`. Shown to them only; they choose. Optional:
        without it nothing is suggested."""

    # These two are asked for one learner's question at a time (see `answers.py`). Optional: without them the AI
    # teacher answers nothing in writing.

    async def answer_covered(self, *, question: str, before: Optional[Tuple[str, str]], again: bool, notes: Dict[str, Any],
                             lang: str) -> Optional[Dict[str, Any]]:
        """What to do with one question: {"do": "answer", "text", "part": a
        part's number or None} when what was taught (`notes`) settles it;
        {"do": "teacher"} for one a person or the whole class should take;
        "chat" for one that asks for nothing; "care" for a learner who may be
        in trouble. `before` = this learner's last question and its answer;
        `again` = that answer was not clear. None when nobody could look."""

    async def check_written(self, *, question: str, before: Optional[Tuple[str, str]], answer: str,
                            notes: Dict[str, Any]) -> Optional[bool]:
        """May that answer be sent? Only on True; None when nobody could look."""


class StorePort(Protocol):
    """Where results are kept. A storage failure never stops a class."""

    async def save_round(self, class_id: str, record: Dict[str, Any]) -> None:
        ...

    async def save_final(self, class_id: str, summary: Dict[str, Any]) -> None:
        ...

    async def save_checkpoint(self, class_id: str, state: Dict[str, Any]) -> None:
        """The class as it stands (place in the lesson, marks, doubts, who
        attended), so another server can carry on after a restart. Saved at
        every step of the lesson; the latest one replaces the one before. A
        round asked again after a restart arrives at save_round with the same
        round_id: keep the later record."""
