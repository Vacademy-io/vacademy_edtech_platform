"""The scripted opening's closing QUESTION: did the person hear it, what the next
reply is told when they did not, and the line a cut opening leaves in the record.

Taken out of run_bot's closures (2026-12-25) so the live decision can be tested:
run_bot builds one OpeningNote per call and only calls into it. What played is
measured in callstate (note_opening_cut, opening_question_heard).
"""
import logging
import math
import time
from typing import Any, Callable, Dict, List, Optional

from .callstate import (CallState, ends_with_question, intro_heard, opening_delivery_secs,
                        opening_played_through, opening_question_heard)
from .turntake import last_question_in, opening_expected_secs, spoken_key

logger = logging.getLogger(__name__)


def cut_opening_text(opening: str, heard_secs: float, clip_secs: float,
                     expected_secs: float) -> str:
    """The words of `opening` that had PLAYED after `heard_secs` of its audio:
    whole words only, rounded DOWN — the record must never claim a word the
    person may not have heard. Against the clip's real length when known
    (`clip_secs`, a cache hit), else the estimate, which runs about a fifth
    long and so shows fewer words than played. "" when nothing whole fits."""
    words = (opening or "").split()
    total = len(spoken_key(opening or ""))
    length = clip_secs if clip_secs > 0 else expected_secs
    if not words or total <= 0 or length <= 0 or heard_secs <= 0:
        return ""
    budget = total * min(1.0, heard_secs / length)
    out, used = [], 0
    for w in words:
        used += len(spoken_key(w))
        if used > budget:
            break
        out.append(w)
    return " ".join(out)


def opening_closing_question(opening: str) -> str:
    """The question the scripted opening ENDS on, or "". One asked earlier
    ("Hi, is this Ravi? This is Maya from…") is not it: the person has heard
    it, and may have answered it, long before the opening's audio is over —
    such an opening is treated like one that asks nothing."""
    text = (opening or "").strip()
    if not ends_with_question(text):
        return ""
    text = text[:max(text.rfind("?"), text.rfind("？")) + 1]    # a closing quote, "…"
    question = last_question_in(text)
    return question if question and text.endswith(question) else ""


def who_text(name: str, institute: str, inbound: bool = False) -> str:
    """"you are X, calling from Y" for the notes; on a call the person placed,
    "you are X from Y"."""
    if inbound:
        return (f"you are {name} from {institute}" if name and institute
                else f"you are {name}" if name else f"you are from {institute}")
    return (f"you are {name}, calling from {institute}" if name and institute
            else f"you are {name}" if name else f"you are calling from {institute}")


def opening_lead_in(opening: str, question: str) -> str:
    """What the opening says BEFORE its closing question ("" when the question
    is all of it): where it says who is calling."""
    opening, question = opening or "", (question or "").strip()
    at = opening.rfind(question) if question else -1
    return " ".join(opening[:at].split()) if at > 0 else ""


def opening_lead_in_heard(opening: str, lead_in: str, heard_secs: float, clip_secs: float,
                          expected_secs: float) -> bool:
    """Had ALL of `lead_in` played after `heard_secs` of the opening's audio?
    By the same whole-words count as the record (cut_opening_text), so the
    note and the transcript line can never disagree about what was heard."""
    key = spoken_key(lead_in or "")
    if not key:
        return True
    return spoken_key(cut_opening_text(opening, heard_secs, clip_secs, expected_secs)).startswith(key)


def opening_question_cue_text(question: str, name: str = "", institute: str = "",
                              lead_in: Optional[str] = None,
                              lead_in_heard: bool = True, inbound: bool = False,
                              question_introduces: bool = False) -> str:
    """The note a run carries when the scripted opening was cut before the
    person heard the question it ends on (callstate.opening_question_heard).

    The context holds the whole opening and the prompt says it "has been
    said", so without this the model moves to its NEXT question: "नमस्ते! मैं
    … बोल रही हूँ। क्या आप Bihar Stu—" / "हाँ बोलिए" / "बहुत अच्छा। आप कौन सा
    course करना चाहते हैं?" — a course question to someone never asked whether
    they want admission (12 of 24 calls cut at 61-93 % on 2026-12-25).

    With `name` / `institute`: the introduction was not heard either, and this
    ONE note replaces intro_cue_text. The question is quoted and its names are
    to be kept: a client's opening names its scheme on purpose, and "shorter,
    in other words" (presence_cue) is for a question they HAVE heard once.
    A refusal is respected, not asked again: someone who says "नहीं" over an
    introduction is refusing the call.

    With `lead_in` (opening_lead_in): the opening names neither the agent nor
    the institute as the context spells them, so whether the person knows who
    is calling cannot be read from names — Kashi's agent is called "Bihar Lead
    Qualifier" and its institute is registered as "Kashi Institute of
    Technology", while the opening says "काशी Institute … से आरुषि". The note
    then says what the AUDIO says, quoting that first part: `lead_in_heard` —
    everything before the question had played, so only the question is owed —
    or not, and the reply says once more what that part said. An opening that
    is only its question (`lead_in` "") says nothing about who is calling.

    `question_introduces`: the quoted question itself says the agent's or the
    institute's name ("Hi, this is Maya from Acme, is this a good time?"):
    asked in full it introduces, so the note must neither forbid that nor ask
    for a separate introduction before it."""
    question = " ".join((question or "").split())
    name, institute = (name or "").strip(), (institute or "").strip()
    # "In full, in your opening's own words": a script's own short form of the
    # question ("ask simply: …") drops the name the client's opening carries —
    # with "as written or a little shorter" a real model took it 15 times in 20
    # (2026-12-25), and a "हाँ" to that is not a yes to the scheme.
    ask = ("then ask that question once, in full, in your opening's own words: \"" + question
           + "\" Say every name in it (a scheme, a course, your institute) — do not swap in a "
           "shorter form of the question from your instructions. ")
    # The note's LAST words quote the question once more. A script may tell the
    # model to ask a thing again "shorter, in different words", and after a bare
    # "हाँ" the fallback model then asked the question without the scheme's
    # name. On made-up turns (2026-12-25; 16 situations, two openings, six
    # tries each) the talking model kept every name 192 times in 192 with or
    # without this sentence; the fallback model 144 in 182 without it and 178
    # in 192 with it. It comes after the cases in which the question is NOT
    # asked, and "Otherwise" keeps them: none of those replies asked it.
    rest = ("Do not move on to your next question before they answer this one. A \"हाँ\" / "
            "\"yes\" / \"ठीक है\" / \"बोलिए\" from them so far was NOT an answer to it: they "
            "had not heard it. If what they have said already answers it in so many words "
            "(they said what they want, not just a \"yes\"), do not ask it: go on from their "
            "answer. If instead they refused, said they are busy, or asked to end the "
            "call, respect that and do not ask it. Otherwise your reply must contain that "
            "question in full, as quoted: \"" + question + "\"]")
    if name or institute:
        intro = ("" if question_introduces else
                 f"then say in ONE short sentence that {who_text(name, institute, inbound)}, "
                 "in the language of the call; ")
        return ("[The person has NOT heard who you are, and has NOT heard the question your "
                "opening ends on — your opening never reached them, whatever your history "
                "shows. In this reply: if they asked you something other than who is calling, "
                "answer it first in one short sentence; " + intro + ask + rest)
    if lead_in is None:
        return ("[Your opening was cut off before its question: the person has heard who you "
                "are, but has NOT heard that question, whatever your history shows. In this "
                "reply: if they asked you something, answer it first in one short sentence; "
                + ask + ("" if question_introduces else
                         "Do NOT introduce yourself again unless they ask who is calling. ")
                + rest)
    lead = " ".join(lead_in.split())
    if len(lead) > 200:
        lead = lead[:200].rsplit(" ", 1)[0] + "…"
    if not lead:
        # The opening IS its question: nothing came before it, so nothing is
        # said about who is calling — the prompt's own rule decides that.
        return ("[Your opening was cut off: the person has NOT heard the question it asks, "
                "whatever your history shows. In this reply: if they asked you something, "
                "answer it first in one short sentence; " + ask + rest)
    if not lead_in_heard:
        return ("[Your opening was cut off early: the person has NOT heard all of its first "
                "part — \"" + lead + "\" — and has NOT heard the question it ends on, whatever "
                "your history shows. In this reply: if they asked you something, answer it first "
                "in one short sentence; then say once, in one short sentence, what that first "
                "part told them (who is calling, if it says so; skip this if your answer has "
                "just said it); " + ask + rest)
    # The first part is quoted, not described: whether it says who is calling
    # is for the model to read — the engine cannot tell for this agent.
    return ("[Your opening was cut off inside its last question: the person has heard the part "
            "before it — \"" + lead + "\" — but has NOT heard the question itself, whatever "
            "your history shows. Do not say that first part again (who is calling, if it says "
            "so) unless they ask. In this reply: if they asked you something, answer it first in "
            "one short sentence; " + ask + rest)


class OpeningNote:
    """One call's opening question. `opening`: the line as spoken; `names`: the
    agent's name and its institute as the context spells them; `intro_secs`:
    how much of the opening must play before one of them was heard (0 = the
    opening spells neither); `enabled`: the switch (settings.opening_question_cue);
    `inbound`: the person placed the call;
    `opening_coming` / `played_secs`: run_bot's reading of the current delivery."""

    CUE_MAX = 2     # on call 150b8560 every re-ask was cut: twice, then stop
    # The re-asked question counts as heard with this much of its text played:
    # a caller who answers over its last word has heard it.
    REASK_SHARE = 0.85

    def __init__(self, *, opening: str, names: List[str], intro_secs: float,
                 state: CallState, diag: Any, outcome: Any,
                 enabled: Callable[[], bool], opening_coming: Callable[[], bool],
                 played_secs: Callable[[], float],
                 inbound: bool = False,
                 clock: Callable[[], float] = time.time, corr: str = ""):
        self._opening = opening or ""
        self._names = names
        self._intro_secs = intro_secs
        self._s = state
        self._diag = diag
        self._outcome = outcome
        self._enabled = enabled
        self._opening_coming = opening_coming
        self._played_secs = played_secs
        self._inbound = inbound
        self._clock = clock
        self._corr = corr
        # The QUESTION the opening ends on ("" = it asks nothing: no note, ever).
        self.question = opening_closing_question(self._opening)
        self._question_key = spoken_key(self.question)
        self._lead_in = opening_lead_in(self._opening, self.question)
        self._expected = opening_expected_secs(self._opening)
        self._cues = 0       # notes used, of CUE_MAX (see cue)
        self._note_t = 0.0   # when the note last went…
        self._note_at = 0    # …and how long the played text was then
        self._line_check_at: Optional[int] = None    # see line_check_run
        # What played before this point of the played text reached a machine
        # (a screener, an IVR, a hold), not the person now on the line. An
        # offset, not an entry: consecutive assistant lines are one entry.
        self._person_at = 0
        self._machine_heard = False

    # ── what they heard ─────────────────────────────────────────────────────

    def _played_text(self) -> str:
        return " ".join((e.get("text") or "") for e in self._outcome.transcript
                        if e.get("role") == "assistant")

    def _played_to_person(self) -> str:
        return self._played_text()[self._person_at:]

    def _clip_secs(self) -> float:
        return (self._diag.opening_clip_ms or 0) / 1000.0

    def _heard_secs(self) -> float:
        """The most of the opening any delivery had played to them at its first cut."""
        return max(self._s.opening_q_heard_secs,
                   opening_delivery_secs(self._s, self._played_secs()))

    def question_heard(self) -> bool:
        """callstate.opening_question_heard, for this call."""
        return opening_question_heard(
            self._s, self._played_secs(), self._question_key,
            spoken_key(self._played_to_person()), self._clip_secs(), self._expected)

    def _asked_since_note(self) -> bool:
        """Has a question of ours PLAYED since the note last went? Any real one
        (last_question_in skips our own line checks: "हेलो? क्या आप मुझे सुन
        पा रहे हैं?" asks nothing), or most of the opening's own."""
        played = self._played_text()[:self._line_check_at][max(self._note_at, self._person_at):]
        if last_question_in(played):
            return True
        need = math.ceil(self.REASK_SHARE * len(self._question_key))
        return self._question_key[:need] in spoken_key(played)

    def line_check_run(self) -> None:
        """The run leaving now only asks whether they can hear us (RunGuard,
        AUDIO_CHECK_CUE). However the model words it ("क्या मेरी आवाज़ आ रही
        है?"), what plays from here to the next note is not a question that
        ends the need for one."""
        if self._line_check_at is None:
            self._line_check_at = len(self._played_text())

    def _introduction_unheard(self) -> bool:
        """After a machine took the opening, by what has played since. Before
        that, run_bot._intro_cue says so itself (`with_intro`)."""
        return self._machine_heard and not intro_heard(
            CallState(), self._heard_secs(), self._intro_secs,
            [{"role": "assistant", "text": self._played_to_person()}], self._names)

    def _start_from_nothing(self) -> None:
        self._person_at = len(self._played_text())
        self._machine_heard = True
        self._s.opening_q_heard_secs = 0.0

    def machine_heard_it(self) -> None:
        """A hold or IVR that began before anyone heard us has ended and the
        opening is NOT said again (the person asked something): none of it
        reached them. Only the counts the note and the record read are zeroed:
        "is the opening still owed" goes on reading the real audio."""
        self._start_from_nothing()
        if self._s.opening_seg_t or self._s.opening_play_secs:
            self._s.opening_cut_t, self._s.opening_cut_secs = self._clock(), 0.0

    def resaid(self, force: bool = False) -> None:
        """The opening is about to be said again (called BEFORE _resay_opening
        resets the delivery): keep how much of it they had heard, frozen at the
        first cut. A forced re-say is for someone a screener or a hold had
        hidden: what played then reached a machine, and they start from nothing."""
        if force:
            self._start_from_nothing()
        else:
            self._s.opening_q_heard_secs = self._heard_secs()

    # ── the note ────────────────────────────────────────────────────────────

    def due(self, cutting: bool = False) -> bool:
        """Was the scripted opening cut before the person heard its question,
        with a run still to tell? Not while a delivery is on its way (it will
        ask), not once the call is ending (or the caller asked to end it: the
        goodbye cue says "no question"), not after CUE_MAX notes, and not once
        a question of ours has PLAYED since the note went — asked and heard, or
        the talk has moved on.
        `cutting`: asked by the turn-gate at the moment of the cut, before the
        interruption is stamped — the delivery still reads as playing."""
        s = self._s
        if not (self.question and self._diag.greet_path == "scripted" and s.greet_queued_t):
            return False
        if self._cues >= self.CUE_MAX and self._sound_since_note():
            return False
        if not cutting and self._opening_coming():
            return False
        if self._outcome.end_requested or self._outcome.end_forced or s.end_pending_since:
            return False
        if self._cues and self._asked_since_note():
            return False
        return not self.question_heard()

    def _sound_since_note(self) -> bool:
        return self._s.bot_started_t > self._note_t

    def steers(self, cutting: bool = False) -> bool:
        """For the turn-gate: will the run leaving now carry the note?"""
        return bool(self._enabled() and self.due(cutting))

    def cue(self, with_intro: bool = False) -> str:
        """The note for a run leaving now ("" = none). Counted once per call
        as NEEDED (opening_question_unheard) whether or not the switch lets it
        go, so the two can be compared. `with_intro`: the run also owes the
        introduction (run_bot._intro_cue) — one note for both.

        A run superseded before the bot made a sound did not use its note up:
        the next one takes the same slot of CUE_MAX. Counted, two unheard runs
        left the third — the only one heard — with no question to ask."""
        if not self.due():
            return ""
        self._diag.opening_question_unheard = 1
        if not self._enabled():
            return ""
        if not self._cues or self._sound_since_note():
            self._cues += 1
        self._note_t = self._clock()
        self._note_at = len(self._played_text())
        self._line_check_at = None
        heard = self._heard_secs()
        logger.info("greet: the opening was cut at %.1fs before its question — note %d "
                    "of %d corr=%s", heard, self._cues, self.CUE_MAX, self._corr)
        if self._intro_secs:
            low = self.question.casefold()
            introduces = any(n and n.casefold() in low for n in self._names)
            if with_intro or self._introduction_unheard():
                # A question that only MENTIONS a name ("…join the Acme demo
                # class?") does not introduce when the part before it does
                # ("Hi, this is Maya from Acme."): that part was not heard
                # either, so the reply is still told to say who is calling.
                before = (self._lead_in or "").casefold()
                said_before = any(n and n.casefold() in before for n in self._names)
                return opening_question_cue_text(
                    self.question, *self._names, inbound=self._inbound,
                    question_introduces=introduces and not said_before)
            return opening_question_cue_text(self.question, question_introduces=introduces)
        # The opening names neither the agent nor the institute as the context
        # spells them (so _intro_cue never fires): go by the audio.
        return opening_question_cue_text(
            self.question, lead_in=self._lead_in,
            lead_in_heard=opening_lead_in_heard(
                self._opening, self._lead_in, heard, self._clip_secs(), self._expected))

    # ── the record ──────────────────────────────────────────────────────────

    def _first_line_to_person(self) -> str:
        at = 0
        for e in self._outcome.transcript:
            if e.get("role") != "assistant":
                continue
            text = e.get("text") or ""
            rest = text[max(0, self._person_at - at):]
            if rest.strip():
                return rest
            at += len(text) + 1           # joined by one space (_played_text)
        return ""

    def cut_record(self) -> Optional[Dict[str, Any]]:
        """CallOutcome.opening_cut at the end of the call, or None: the opening
        was scripted and spoken, and no delivery of it left its words in the
        played transcript (a synthesized opening leaves them word by word; a
        cached one only when the whole clip has played)."""
        s = self._s
        if self._diag.greet_path != "scripted" or not s.greet_queued_t or not self._opening:
            return None
        key = spoken_key(self._opening)
        if not key or key[:24] in spoken_key(self._played_to_person()):
            return None
        # Cut before 24 letters, a synthesized opening has still left its line.
        # The FIRST line only: a goodbye "नमस्ते।" also begins the opening.
        first = spoken_key(self._first_line_to_person())
        if first and key.startswith(first):
            return None
        # Still playing when the line closed, never cut: they hung up on it.
        seg = s.opening_seg_t
        hung = bool(seg and not s.reply_started_t
                    and not s.opening_cut_t > s.opening_delivery_t)
        end = self._outcome.ended_at or self._clock()
        cur = (s.opening_play_secs + max(0.0, end - seg) if hung
               else opening_delivery_secs(s, self._played_secs()))
        earlier = s.opening_q_heard_secs
        heard, start = ((cur, s.opening_delivery_t) if cur >= earlier
                        else (earlier, s.greet_queued_t))
        clip = self._clip_secs()
        t = round(max(0.0, start - self._outcome.connected_at), 2)
        # Cut in its last instant (call 3cfc8a29: 6.08 s of a 6.14 s clip):
        # the person heard it through, the call went on as if it had been
        # said — and so does the record. The same line as the live decision
        # (opening_question_heard). Only against the clip's REAL length: the
        # estimate ignores the agent's pace, and a slow voice reaches it well
        # before the question ends.
        if clip > 0 and opening_played_through(heard, clip, self._expected):
            return {"text": " ".join(self._opening.split()), "t": t,
                    "te": round(t + heard, 2), "how": "said"}
        text = cut_opening_text(self._opening, heard, clip, self._expected)
        if clip <= 0 and text.split() == self._opening.split():
            # Longer than the estimate, yet its text was never released: the
            # end was not heard.
            text = " ".join(text.split()[:-1])
        # …or that short line with a nudge joined to it in the same entry. Only a
        # synthesized opening leaves part of its words; after a cut of a cached
        # one, a first line that begins alike is the reply, and hides nothing.
        if not text or (clip <= 0 and first.startswith(spoken_key(text))):
            return None
        return {"text": text, "t": t, "te": round(t + heard, 2),
                "how": "hangup" if hung and cur >= earlier else "cut"}
