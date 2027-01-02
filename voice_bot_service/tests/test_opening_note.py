"""The live decision about a cut opening (app/opening_note.OpeningNote), taken
out of run_bot's closures on 2026-12-25 so that it can be tested by what it
DOES: 20 of 25 changes to those closures left every unit test green.

One call is played by hand on a fake clock: the opening's audio, cuts, what
reached the played transcript, runs leaving. Lines are synthetic.
"""
import inspect
from types import SimpleNamespace

import pytest

import app.bot as b
import app.callstate as cs
from app.callstate import CallState
from app.opening_note import OpeningNote, opening_closing_question
from app.turntake import caller_wants_to_end, opening_expected_secs, spoken_key

AGENT, INSTITUTE = "आरुषि", "Test Institute"
QUESTION = "क्या आप Bihar Student Credit Card Scheme के तहत college में admission लेना चाहते हैं?"
LEAD_IN = "नमस्ते! मैं Test Institute, वाराणसी से आरुषि बोल रही हूँ।"
OPENING = f"{LEAD_IN} {QUESTION}"
CLIP = 7.72
NUDGE = "हेलो? क्या आप मुझे सुन पा रहे हैं?"
LABEL = ("Lead Qualifier", "Test Institute of Technology")      # neither is spelt in the opening


class Call:
    """What run_bot keeps for the opening, driven by a fake clock."""

    def __init__(self, opening=OPENING, names=(AGENT, INSTITUTE), clip=CLIP, on=True,
                 inbound=False, greet_path="scripted"):
        self.now = 1000.0
        self.s = CallState(greet_queued_t=1000.0, opening_delivery_t=1000.0)
        self.diag = SimpleNamespace(greet_path=greet_path, opening_clip_ms=int(clip * 1000),
                                    opening_question_unheard=0)
        self.outcome = SimpleNamespace(transcript=[], end_requested=False, end_forced=False,
                                       connected_at=999.0, ended_at=None)
        self.on = on
        self.coming = False
        self.note = OpeningNote(
            opening=opening, names=list(names),
            intro_secs=b.opening_intro_secs(opening, names), state=self.s, diag=self.diag,
            outcome=self.outcome, enabled=lambda: self.on, opening_coming=lambda: self.coming,
            played_secs=self.played_secs, inbound=inbound, clock=lambda: self.now)

    def played_secs(self):
        """run_bot._opening_played_secs."""
        seg = self.s.opening_seg_t
        if not seg:
            return self.s.opening_play_secs
        end = self.s.last_cut_t if self.s.last_cut_t > seg else self.now
        return self.s.opening_play_secs + max(0.0, end - seg)

    def resay(self, force=False):
        """run_bot._resay_opening's bookkeeping."""
        s = self.s
        s.opening_heard_secs = max(s.opening_heard_secs, self.played_secs())
        self.note.resaid(force)
        s.opening_delivery_t, s.opening_play_secs = self.now, 0.0
        s.opening_seg_t = self.now if s.bot_speaking else 0.0
        s.opening_queued_t = self.now + 0.5
        return self

    def wait(self, secs):
        self.now += secs
        return self

    def sound(self):
        """The bot's audio starts."""
        self.wait(0.1)
        self.s.bot_speaking, self.s.bot_started_t = True, self.now
        if not self.s.reply_started_t:
            self.s.opening_seg_t = self.s.opening_seg_t or self.now
        return self

    def silence(self):
        if self.s.opening_seg_t:
            self.s.opening_play_secs += self.now - self.s.opening_seg_t
            self.s.opening_seg_t = 0.0
        self.s.bot_speaking = False
        return self

    def cut(self, played=None):
        """The caller talks over it, `played` seconds in."""
        if played is not None:
            self.sound().wait(played)
        cs.note_opening_cut(self.s, self.now)
        self.s.last_cut_t = self.now
        return self.silence()

    def says(self, text, role="assistant"):
        t = self.outcome.transcript
        if role == "assistant" and t and t[-1]["role"] == "assistant":
            t[-1]["text"] += " " + text                # as the recorder merges them
        else:
            t.append({"role": role, "text": text})
        return self

    def hears(self, text):
        return self.says(text, role="user")

    def reply(self, text):
        self.s.reply_started_t = self.wait(0.5).now
        return self.sound().says(text).wait(2.0).silence()


def cut_at_70(**kw):
    return Call(**kw).cut(0.7 * CLIP).hears("हाँ जी बोलिए।")


# ── when a run carries the note ─────────────────────────────────────────────

def test_a_cut_before_the_question_is_told_and_counted():
    c = cut_at_70()
    assert c.note.steers() and QUESTION in c.note.cue()
    assert c.diag.opening_question_unheard == 1


def test_the_switch_off_sends_no_note_but_still_counts_the_need():
    c = cut_at_70(on=False)
    assert c.note.cue() == "" and c.note.cue(True) == ""
    assert c.diag.opening_question_unheard == 1
    assert not c.note.steers() and not c.note.steers(True), "the turn-gate's cues as before"
    assert c.note.due(), "the need itself does not depend on the switch"


def test_no_note_when_the_question_was_heard_or_there_was_no_scripted_opening():
    assert Call().cut(0.95 * CLIP).note.cue() == ""
    assert Call().cut(0.5).says(OPENING).note.cue() == ""
    assert Call(greet_path="callee_spoke_first").cut(3.0).note.cue() == ""
    c = Call()
    c.s.greet_queued_t = 0.0
    assert c.cut(3.0).note.cue() == "", "the greet never queued it"


def test_the_clips_length_is_read_in_seconds_and_without_it_the_estimate_is_used():
    expected = opening_expected_secs(OPENING)
    assert Call(clip=0).cut(0.72 * expected).note.cue()
    assert Call(clip=0).cut(0.76 * expected).note.cue() == ""


def test_not_while_a_delivery_is_on_its_way_except_at_the_moment_of_the_cut():
    c = cut_at_70()
    c.coming = True
    assert c.note.cue() == "" and not c.note.steers()
    assert c.note.steers(True), "the turn-gate asks before the interruption is stamped"


def test_the_third_run_gets_none():
    c = cut_at_70()
    for _ in range(2):
        assert c.note.cue()
        c.reply("जी,").hears("हाँ")
    assert c.note.cue() == "" and not c.note.steers(True)


@pytest.mark.parametrize("attr", ["end_requested", "end_forced"])
def test_no_note_once_the_call_is_ending(attr):
    c = cut_at_70()
    setattr(c.outcome, attr, True)
    assert c.note.cue() == "" and not c.note.steers(True)
    assert c.diag.opening_question_unheard == 0


def test_no_note_while_the_end_is_pending():
    c = cut_at_70()
    c.s.end_pending_since = c.now
    assert c.note.cue() == ""


def test_wrong_number_over_the_opening_is_a_request_to_end():
    """The turn-gate sets end_forced for these words before the run leaves."""
    assert caller_wants_to_end("wrong number है")


# ── the cap counts notes that could be heard ────────────────────────────────

def test_runs_superseded_before_a_sound_share_one_slot():
    c = Call(clip=CLIP).cut(1.0).hears("fees कितनी है?")
    for _ in range(4):                                       # pieces, no bot audio between
        assert "has NOT heard who you are" in c.note.cue(True)
        c.wait(0.8).hears("और hostel?")
    c.reply("जी,").hears("हाँ")
    assert c.note.cue(), "the second slot"
    c.wait(0.5)
    assert c.note.cue(), "…also shared until it makes a sound"
    c.reply("जी,").hears("हाँ")
    assert c.note.cue() == ""


# ── a question of ours has played since the note ────────────────────────────

def test_no_second_note_once_a_real_question_of_ours_has_played():
    c = cut_at_70()
    assert c.note.cue()
    c.reply("जी। आप किस शहर से बात कर रहे हैं?").hears("पटना")
    assert c.note.cue() == ""


def test_a_question_played_before_the_note_does_not_count():
    c = Call().cut(0.7 * CLIP).says("जी, एक minute दीजिए, ठीक है?").hears("हाँ")
    assert c.note.cue()
    c.reply("जी,").hears("बोलिए")
    assert c.note.cue()


def test_our_own_line_check_is_not_a_question_that_ends_the_note():
    c = cut_at_70()
    assert c.note.cue()                                      # its reply is cut unheard…
    c.wait(8.0).sound().says(NUDGE).wait(2.0).silence().hears("हाँ जी")
    assert c.note.cue(), "the nudge asked nothing about admission"


def test_the_re_asked_question_counts_as_heard_without_its_last_word():
    c = cut_at_70()
    assert c.note.cue()
    c.reply("जी, " + QUESTION.rsplit(" ", 1)[0]).hears("जी हाँ बिल्कुल लेना है")
    assert c.note.cue() == "", "a clear yes to the question must not be thrown away"


def test_half_of_the_re_asked_question_is_not_heard():
    c = cut_at_70()
    assert c.note.cue()
    words = QUESTION.split()
    c.reply(" ".join(words[:len(words) // 2])).hears("हाँ")
    assert c.note.cue()
    # …nor is 80 % of it
    c = cut_at_70()
    assert c.note.cue()
    part = [w for i, w in enumerate(words)
            if len(spoken_key(" ".join(words[:i + 1]))) <= 0.8 * len(spoken_key(QUESTION))]
    c.reply(" ".join(part)).hears("हाँ")
    assert c.note.cue()


@pytest.mark.parametrize("check", ["क्या मेरी आवाज़ आ रही है?", "Are you able to hear me?"])
def test_the_question_of_an_audio_check_run_does_not_end_the_need(check):
    c = cut_at_70()
    assert c.note.cue()
    c.reply("जी,").hears("Hello.")
    c.note.line_check_run()                                  # RunGuard: the "hello twice" run
    c.reply(check).hears("हाँ, आ रही है")
    assert c.note.cue(), "still due for the run after the audio check"
    c.reply("जी। " + QUESTION).hears("हाँ")
    assert c.note.cue() == "" and not c.note.due()


def test_two_audio_checks_in_a_row_still_leave_the_need():
    c = cut_at_70()
    assert c.note.cue()
    for _ in range(2):
        c.note.line_check_run()
        c.reply("क्या मेरी आवाज़ आ रही है?").hears("Hello.")
    assert c.note.cue()


def test_a_question_after_the_audio_check_is_behind_us_counts_again():
    c = cut_at_70()
    c.note.line_check_run()                                  # the first run was the check
    c.reply("क्या मेरी आवाज़ आ रही है?").hears("हाँ")
    assert c.note.cue()
    c.reply("जी। आप किस शहर से हैं?").hears("पटना")
    assert c.note.cue() == "", "the first note's reply asked a real question"


def test_a_question_a_machine_heard_after_the_note_does_not_end_the_need():
    """The note's reply asked a call screener; then the person came on and cut
    the re-said opening: "asked since the note" starts from them."""
    c = cut_at_70()
    assert c.note.cue()
    c.reply("जी। आप किस शहर से बात कर रहे हैं?").hears("Hello?").resay(force=True)
    c.s.reply_started_t = 0.0
    c.wait(1.0).cut(3.0).hears("हाँ जी")
    assert QUESTION in c.note.cue()


# ── the opening ends on its question, or it has none ────────────────────────

ASKS_FIRST = ("नमस्ते, क्या मैं रवि जी से बात कर रही हूँ? मैं Test Institute से आरुषि बोल रही हूँ, "
              "आपने admission के लिए form भरा था, उसी बारे में बात करनी थी।")


@pytest.mark.parametrize("opening", [
    ASKS_FIRST, "Hi, is this Rita? This is Maya from Acme Tutors, calling about the maths class."])
@pytest.mark.parametrize("share", [0.3, 0.62, 0.8, 0.88])
@pytest.mark.parametrize("clip", [CLIP, 0])
def test_an_opening_that_asks_first_and_then_introduces_gets_no_note(opening, share, clip):
    secs = share * (clip or opening_expected_secs(opening))
    c = Call(opening=opening, clip=clip).cut(secs).hears("हाँ जी, बोलिए")
    assert c.note.question == "" and c.note.cue() == "" and not c.note.steers(True)
    assert c.diag.opening_question_unheard == 0


@pytest.mark.parametrize("opening,want", [
    (OPENING, QUESTION), (ASKS_FIRST, ""), ("नमस्ते।", ""), ("", ""), (None, ""),
    ("Hi. Is this a good time?", "Is this a good time?"),
    ("Is this Ravi? Is this a good time?”", "Is this a good time?"),
    ("Is this Ravi? Hello? Can you hear me?", ""),            # ends on a line check
    ("Hi, is this Ravi? This is Maya.", "")])
def test_the_closing_question_is_the_last_sentence_or_nothing(opening, want):
    assert opening_closing_question(opening) == want


def _prompt(opening, name=AGENT, institute=INSTITUTE):
    return b.build_system_prompt({"instituteName": institute, "agent": {
        "name": name, "systemPrompt": "Bot: hi. " * 80, "direction": "OUTBOUND",
        "openingLine": opening}})


def test_the_prompt_speaks_of_the_note_only_when_the_opening_ends_on_a_question():
    assert "did NOT hear the question that opening ends on" in _prompt(OPENING)
    assert "did NOT hear the question" not in _prompt(ASKS_FIRST)
    assert "how much of that opening" in _prompt(OPENING, *LABEL)
    assert "how much of that opening" not in _prompt(ASKS_FIRST, *LABEL)


# ── which shape the note takes ──────────────────────────────────────────────

def test_with_the_introduction_owed_too_the_note_names_the_agent():
    n = Call().cut(1.0).note.cue(True)
    assert f"then say in ONE short sentence that you are {AGENT}, calling from {INSTITUTE}" in n
    n = Call(inbound=True).cut(1.0).note.cue(True)
    assert f"that you are {AGENT} from {INSTITUTE}, in the language" in n and "calling from" not in n


def test_names_spelt_and_heard_leave_only_the_question():
    n = cut_at_70().note.cue()
    assert "the person has heard who you are, but has NOT heard that question" in n
    assert "Do NOT introduce yourself again unless they ask who is calling. " in n


def test_a_question_that_carries_the_introduction_is_not_forbidden_to_introduce():
    one = "Hi, this is Maya from Acme Tutors, is this a good time to talk?"
    for names in (("Maya", "Other Name"), ("Other", "Acme Tutors")):
        n = Call(opening=one, names=names).cut(0.7 * CLIP).note.cue()
        assert one in n and "has NOT heard that question" in n
        assert "Do NOT introduce yourself again" not in n
        # …nor asked to say it twice when it was cut before the name
        n = Call(opening=one, names=names).cut(0.3).note.cue(True)
        assert "has NOT heard who you are" in n and "ONE short sentence that you are" not in n
        assert "answer it first in one short sentence; then ask that question once, in full" in n
    two = "Hi, this is Maya from Acme Tutors. Is this a good time to talk?"
    n = Call(opening=two, names=("Maya", "")).cut(0.3).note.cue(True)
    assert ("in one short sentence; then say in ONE short sentence that you are Maya, in the "
            "language of the call; then ask that question once") in n
    n = Call(opening=two, names=("Maya", "")).cut(0.7 * CLIP).note.cue()
    assert "Do NOT introduce yourself again" in n
    # The question only MENTIONS the institute; the sentence before it is the
    # introduction, and that was not heard either: the reply still says who calls.
    three = "Hi, this is Maya from Acme Tutors. Would you like to join the Acme Tutors demo class?"
    n = Call(opening=three, names=("Maya", "Acme Tutors")).cut(0.3).note.cue(True)
    assert "has NOT heard who you are" in n
    assert "then say in ONE short sentence that you are Maya, calling from Acme Tutors" in n
    assert "Would you like to join the Acme Tutors demo class?" in n
    # …while a name that only the question holds still makes the question the introduction
    four = "Hello! Is this a good time to hear about the Acme Tutors demo class from Maya?"
    n = Call(opening=four, names=("Maya", "Acme Tutors")).cut(0.3).note.cue(True)
    assert "ONE short sentence that you are" not in n


def test_a_label_for_a_name_goes_by_the_audio():
    inside = Call(names=LABEL).cut(0.7 * CLIP).note.cue()
    assert "cut off inside its last question" in inside and LEAD_IN in inside
    early = Call(names=LABEL).cut(0.2 * CLIP).note.cue()
    assert "cut off early" in early and LEAD_IN in early


def test_every_shape_keeps_the_words_the_tests_and_the_simulator_find_notes_by():
    for c, intro in ((Call(), True), (Call(), False), (Call(names=LABEL), False),
                     (Call(opening=QUESTION, names=LABEL), False)):
        n = c.cut(0.2 * CLIP).note.cue(intro)
        assert n.startswith("[") and n.endswith("]") and "has NOT heard" in n and "question" in n
        early_answer = ("they had not heard it. If what they have said already answers it in so "
                        "many words (they said what they want, not just a \"yes\"), do not ask "
                        "it: go on from their answer. If instead they refused")
        assert n.count(early_answer) == 1


# ── a machine heard it, not the person ──────────────────────────────────────

def _full_delivery_to_a_screener(**kw):
    c = Call(**kw).sound().wait(CLIP).says(OPENING).silence().wait(2.0).hears("Hello?")
    c.resay(force=True)
    return c


def test_a_forced_re_say_starts_from_nothing():
    """Heard in full by a call screener; the person cuts the re-said one."""
    c = _full_delivery_to_a_screener()
    assert c.s.opening_q_heard_secs == 0.0 and c.s.opening_play_secs == 0.0
    c.cut(5.0).hears("हाँ बोलिए")
    assert QUESTION in c.note.cue()
    rec = c.note.cut_record()
    assert rec["how"] == "cut" and OPENING.startswith(rec["text"]) and rec["te"] - rec["t"] == \
        pytest.approx(5.0, abs=0.02)


def test_a_forced_re_say_also_drops_what_an_earlier_re_say_had_kept():
    c = Call().cut(3.0)
    c.resay()
    c.wait(1.0).cut(0.5)
    c.resay(force=True)
    assert c.s.opening_q_heard_secs == 0.0


def test_a_forced_re_say_that_plays_through_was_heard():
    c = _full_delivery_to_a_screener().sound().wait(CLIP).says(OPENING).silence()
    assert c.note.cue() == "" and c.note.cut_record() is None


def test_an_ordinary_re_say_keeps_what_the_person_heard_before():
    c = Call().cut(3.0)
    c.resay()
    assert c.s.opening_q_heard_secs == pytest.approx(3.0)
    c.wait(1.0).cut(0.5)
    rec = c.note.cut_record()
    assert rec["te"] - rec["t"] == pytest.approx(3.0, abs=0.02), "the most they heard of it"
    assert rec["t"] == 1.0, "…at the time of that first delivery"


@pytest.mark.parametrize("cut_first", [True, False])
def test_a_hold_that_ends_without_a_re_say_leaves_nothing_heard(cut_first):
    """The IVR took 70 % of the opening; the person asks something: the note
    must agree with HOLD_FIRST_CUE ("They have NOT heard anything…")."""
    c = Call(names=LABEL)
    c.cut(0.7 * CLIP) if cut_first else c.sound().wait(0.7 * CLIP).silence()
    owed = c.played_secs()
    c.wait(5.0)
    c.note.machine_heard_it()
    n = c.hears("किस बारे में?").note.cue()
    assert "has NOT heard all of its first part" in n and "has heard the part before it" not in n
    assert c.played_secs() == owed, "'is the opening still owed' reads the audio, unchanged"
    # names in the opening: the combined shape, although run_bot's own
    # introduction note reads the audio and calls it heard
    c = Call().cut(0.7 * CLIP).wait(5.0)
    c.note.machine_heard_it()
    assert "has NOT heard who you are" in c.note.cue()
    c.reply(f"जी, मैं {AGENT} बोल रही हूँ।").hears("हाँ")
    assert "the person has heard who you are, but" in c.note.cue(), "…until we have said it"


def test_a_hold_before_the_opening_played_forgets_nothing_that_is_still_to_come():
    c = Call().wait(0.2)                                     # queued, no sound yet
    c.note.machine_heard_it()
    c.wait(1.0).cut(0.7 * CLIP)
    assert "the person has heard who you are, but" not in c.note.cue(True)
    assert c.s.opening_cut_secs == pytest.approx(0.7 * CLIP)


# ── the record ──────────────────────────────────────────────────────────────

def test_a_cut_a_hang_up_and_a_cut_in_the_last_instant_are_told_apart():
    cut = cut_at_70().note.cut_record()
    assert cut["how"] == "cut" and OPENING.startswith(cut["text"]) and len(cut["text"]) < len(OPENING)
    assert cut["t"] == 1.0 and cut["te"] == pytest.approx(1.0 + 0.7 * CLIP, abs=0.02)
    c = Call().sound().wait(0.7 * CLIP)                       # still playing when the line closes
    c.outcome.ended_at = c.now
    c.wait(3.0)
    hung = c.note.cut_record()
    assert hung["how"] == "hangup" and hung["text"] == cut["text"]
    said = Call().cut(CLIP - 0.06).note.cut_record()
    assert said["how"] == "said" and said["text"] == OPENING


def test_no_record_when_the_openings_words_are_in_the_transcript_or_nothing_played():
    assert Call().sound().wait(CLIP).says(OPENING).silence().note.cut_record() is None
    # …also when a nudge joined the same entry, so it no longer begins the opening
    assert Call().cut(3.0).says(OPENING).says(NUDGE).note.cut_record() is None
    assert Call().cut(3.0).says("Hmm…").says(OPENING).note.cut_record() is None
    assert Call().note.cut_record() is None
    assert Call(greet_path="callee_spoke_first").cut(3.0).note.cut_record() is None


def test_no_second_copy_of_a_short_synthesized_opening():
    # the second: a slow voice, fewer words out than the estimate would record
    for line in ("नमस्ते! मैं Test", "नमस्ते!"):
        c = Call(clip=0).sound().says(line).wait(1.6)
        c.outcome.ended_at = c.now
        assert c.note.cut_record() is None, line


def test_no_second_copy_when_a_nudge_joined_the_short_line():
    c = Call(clip=0).sound().says("नमस्ते! मैं Test").cut(1.6)
    c.wait(8.0).sound().says(NUDGE).wait(2.0).silence()
    assert len(c.outcome.transcript) == 1
    assert c.note.cut_record() is None


def test_a_reply_that_begins_like_a_cut_cached_opening_does_not_hide_the_cut():
    """A cached clip leaves none of its words when it is cut."""
    c = Call().cut(1.0).hears("कौन?").reply(f"नमस्ते! मैं Test Institute से {AGENT} बोल रही हूँ।")
    assert c.note.cut_record()["text"] == "नमस्ते! मैं Test"


def test_hanging_up_on_a_shorter_re_say_is_recorded_as_the_longer_cut():
    c = Call().cut(3.0)
    c.resay()
    c.sound().wait(1.0)                                      # still playing when they hang up
    c.outcome.ended_at = c.now
    rec = c.note.cut_record()
    assert rec["how"] == "cut" and rec["te"] - rec["t"] == pytest.approx(3.0, abs=0.02)
    # …and one they hung up on after hearing more of it is a hang-up
    c.wait(3.0)
    c.outcome.ended_at = c.now
    assert c.note.cut_record()["how"] == "hangup"


def test_no_second_copy_either_when_a_machine_had_heard_several_lines_before():
    """The first line of the PERSON's: the two the screener heard are skipped."""
    c = Call(clip=0).sound().wait(CLIP).says(OPENING).silence().hears("please hold")
    c.says(NUDGE).hears("Hello?").resay(force=True)
    c.sound().says("नमस्ते! मैं Test").wait(1.6)
    c.outcome.ended_at = c.now
    assert c.note.cut_record() is None


def test_a_goodbye_that_begins_like_the_opening_does_not_hide_the_cut():
    c = cut_at_70().reply("ठीक है जी, कोई बात नहीं।").hears("ok").reply("नमस्ते।")
    assert c.note.cut_record()["how"] == "cut"


def test_said_is_never_recorded_from_an_estimated_length():
    """A slow voice (pace 0.8) needs 10.1 s; cut at 72 % the estimate is passed
    but the question was not heard to its end."""
    real = CLIP * 1.05 / 0.8
    rec = Call(clip=0).cut(0.72 * real).note.cut_record()
    assert rec["how"] == "cut"
    assert OPENING.startswith(rec["text"]) and len(rec["text"]) < len(OPENING)
    # past the whole estimate, with the text never released: still not all of it
    rec = Call(clip=0).cut(0.95 * real).note.cut_record()
    assert rec["how"] == "cut" and rec["text"] == OPENING.rsplit(" ", 1)[0]


# ── the stamp of a cut inside a re-say's grace ──────────────────────────────

def test_a_cut_of_the_re_said_openings_own_audio_is_stamped_inside_the_grace():
    c = Call(names=LABEL).cut(1.0)
    c.resay()
    c.cut(0.27)                                              # 0.37 s after it was queued
    assert c.s.opening_cut_t == c.now and c.s.opening_cut_secs == pytest.approx(0.27)
    for _ in range(2):                                       # two idle nudges play
        c.wait(8.0).sound().wait(3.0).silence()
    assert c.s.opening_play_secs > 6
    assert "has NOT heard all of its first part" in c.note.cue()
    assert c.note.cut_record()["text"] == "नमस्ते! मैं Test", "the 1.0 s of the first delivery"


def test_the_late_stamp_of_the_previous_cut_is_still_ignored():
    c = Call().cut(1.0)
    c.s.bot_speaking = True                                  # not yet reported stopped
    c.resay()
    c.wait(0.05)
    cs.note_opening_cut(c.s, c.now)
    assert not c.s.opening_cut_t > c.s.opening_delivery_t


# ── run_bot only wires it ───────────────────────────────────────────────────

def test_run_bot_hands_the_unit_to_the_gate_the_guard_and_the_record():
    src = " ".join(inspect.getsource(b.run_bot).split())
    for wire in ("enabled=lambda: settings.opening_question_cue, inbound=_inbound,",
                 "opening_coming=_opening_coming, played_secs=_opening_played_secs",
                 "opening_question_unheard=opening_note.steers",
                 "opening_resay_left=lambda: _opening_resays < 2",
                 "opening_heard_by_machine=opening_note.machine_heard_it, inbound=_inbound)",
                 "opening_question_cue=opening_note.cue, on_line_check=opening_note.line_check_run",
                 "note_opening_cut(flags, _now)",
                 "outcome.opening_cut = opening_note.cut_record()",
                 "_inbound = placed_by_the_person(context, agent)",
                 "intro_cue_text(*_intro_names, inbound=_inbound)"):
        assert wire in src, wire
    # read before the delivery's counters are reset
    assert src.index("opening_note.resaid(force)") < src.index('flags["opening_play_secs"] = 0.0')


@pytest.mark.parametrize("context,agent,inbound", [
    ({"direction": "INBOUND"}, {}, True), ({"direction": "inbound"}, {}, True),
    ({}, {"direction": "INBOUND"}, True), ({"direction": None}, {"direction": "Inbound"}, True),
    ({"direction": "OUTBOUND"}, {"direction": "INBOUND"}, False),      # the call's own wins
    ({"direction": "OUTBOUND"}, {}, False), ({}, {}, False), ({"direction": ""}, {}, False)])
def test_who_placed_the_call(context, agent, inbound):
    """An inbound caller must never be told why "we called"."""
    assert b.placed_by_the_person(context, agent) is inbound
    prompt = b.build_system_prompt({**context, "leadPhone": "919800000000", "agent": {
        **agent, "name": AGENT, "systemPrompt": "Bot: hi. " * 80, "openingLine": OPENING}})
    assert ("This is an INCOMING call" in prompt) is inbound, "the prompt reads it the same way"
