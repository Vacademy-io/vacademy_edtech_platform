"""The opening's QUESTION follows what the person HEARD, and a cut opening
still leaves a line in the record (2026-12-25).

Kashi's opening is one cached clip: "नमस्ते! मैं … से आरुषि बोल रही हूँ। क्या
आप Bihar Student Credit Card Scheme के तहत college में admission लेना चाहते
हैं?" — 7.72 s of audio. Its text reaches the played transcript only when the
whole clip has played.

  * Cut at 60-90 % it is past the half that gets it said again, so nothing
    re-says it; the model's context holds the whole opening as said; the
    turn-gate adds "carry on" / "take the NEXT step". 12 of 24 such calls in a
    day's sample went straight to "आप कौन सा course करना चाहते हैं?" — to
    someone never asked whether they want admission.
  * A cut or hung-up-on opening left NO line: the week's review read 1,632
    transcripts as "the agent skipped its introduction".

Lines here are synthetic; the shapes are the live ones (150b8560: a question
at ~45 %; 3cfc8a29: cut 0.06 s before the end, which must stay untouched).
"""
import asyncio
import dataclasses
import inspect
from types import SimpleNamespace

import pytest

import app.bot as b
import app.callstate as cs
import app.diagnostics as dg
from app import report as rpt
from app.callstate import CallState
from app.turntake import last_question_in, opening_expected_secs, spoken_key

D = b.FrameDirection.DOWNSTREAM

AGENT, INSTITUTE = "आरुषि", "Test Institute"
QUESTION = "क्या आप Bihar Student Credit Card Scheme के तहत college में admission लेना चाहते हैं?"
OPENING = f"नमस्ते! मैं Test Institute, वाराणसी से आरुषि बोल रही हूँ। {QUESTION}"
CLIP = 7.72                                  # the real clip of the same-length opening
EXPECTED = opening_expected_secs(OPENING)    # ~9.3 s: the estimate runs a fifth long


# ── what was heard: frozen at the FIRST cut of the delivery ─────────────────

def _playing(now=1000.0, started=3.0):
    """The opening's first delivery, `started` seconds into its audio."""
    return CallState(bot_speaking=True, greet_queued_t=now - started - 0.2,
                     opening_delivery_t=now - started - 0.2, opening_seg_t=now - started)


def test_the_first_cut_of_a_delivery_is_frozen_and_later_cuts_do_not_move_it():
    now = 1000.0
    s = _playing(now, started=5.4)
    cs.note_opening_cut(s, now)
    assert s.opening_cut_t == now and s.opening_cut_secs == pytest.approx(5.4)
    # The reply to that cut plays and is cut too, before reply_started_t is set
    # for a run of our own (a nudge): the opening's number must not grow.
    s.opening_play_secs, s.opening_seg_t = 5.4, now + 2.0
    cs.note_opening_cut(s, now + 4.0)
    assert s.opening_cut_secs == pytest.approx(5.4), "a later cut moved what the opening played"
    assert cs.opening_delivery_secs(s, played_secs=9.9) == pytest.approx(5.4)


def test_an_uncut_delivery_reads_the_live_count():
    s = _playing()
    assert cs.opening_delivery_secs(s, played_secs=2.5) == 2.5


def test_no_stamp_when_the_opening_is_not_what_is_playing():
    now = 1000.0
    s = _playing(now)
    s.opening_seg_t = 0.0                          # the transport already stopped
    cs.note_opening_cut(s, now)
    assert s.opening_cut_t == 0.0
    s = _playing(now)
    s.reply_started_t = now - 1.0                  # a reply's audio is what was cut
    cs.note_opening_cut(s, now)
    assert s.opening_cut_t == 0.0


def test_the_cut_that_caused_a_re_say_is_not_a_cut_of_the_new_delivery():
    """_resay_opening stamps opening_queued_t = now + 0.5: the interruption of
    the old delivery reaches DuckGate a few ms after the re-say is queued."""
    now = 1000.0
    s = _playing(now, started=1.0)
    cs.note_opening_cut(s, now)                    # the first delivery, cut at 1.0 s
    assert s.opening_cut_secs == pytest.approx(1.0)
    # the re-say (what run_bot does)
    s.opening_q_heard_secs = max(s.opening_q_heard_secs, cs.opening_delivery_secs(s, 1.0))
    s.opening_delivery_t, s.opening_play_secs = now + 0.01, 0.0
    s.opening_seg_t, s.opening_queued_t = now + 0.01, now + 0.51
    cs.note_opening_cut(s, now + 0.05)             # the late stamp of the SAME cut
    assert not s.opening_cut_t > s.opening_delivery_t, "the old cut was taken for a cut of the re-say"
    assert cs.opening_delivery_secs(s, played_secs=0.04) == 0.04
    cs.note_opening_cut(s, now + 6.0)              # a real cut of the re-said opening
    assert s.opening_cut_secs == pytest.approx(5.99)
    assert s.opening_q_heard_secs == pytest.approx(1.0)


# ── was the question heard ──────────────────────────────────────────────────

def _heard(played, clip=CLIP, earlier=0.0, played_text=""):
    s = CallState(opening_q_heard_secs=earlier)
    return cs.opening_question_heard(s, played, spoken_key(QUESTION), spoken_key(played_text),
                                     clip, EXPECTED)


def test_a_cut_at_seventy_percent_did_not_reach_the_question():
    assert not _heard(0.45 * CLIP)
    assert not _heard(0.70 * CLIP)
    assert not _heard(0.88 * CLIP)


def test_a_cut_in_the_last_instant_did():
    """3cfc8a29: 6.08 s of a 6.14 s clip — the caller answered the question."""
    assert _heard(6.08, clip=6.14)
    assert _heard(0.91 * CLIP)
    assert _heard(CLIP)


def test_without_the_clips_length_the_estimate_is_used_at_three_quarters():
    """A synthesized opening has no clip length; the estimate runs 17-22 % long,
    so 0.75 of it is the same ~90 % of the audio."""
    assert EXPECTED > CLIP
    assert not _heard(0.70 * EXPECTED, clip=0.0)
    assert _heard(0.76 * EXPECTED, clip=0.0)
    assert cs.OPENING_QUESTION_ESTIMATE_SHARE * EXPECTED == pytest.approx(
        cs.OPENING_QUESTION_CLIP_SHARE * CLIP, rel=0.08)


def test_the_question_in_what_played_is_heard_whatever_the_audio_says():
    assert _heard(0.0, played_text="जी। " + QUESTION)
    assert _heard(0.0, played_text=OPENING)
    assert not _heard(0.0, played_text="नमस्ते! मैं Test Institute से बोल रही हूँ।")


def test_an_earlier_delivery_that_reached_the_question_still_counts():
    assert _heard(0.5, earlier=7.3)
    assert not _heard(0.5, earlier=4.0)


def test_one_threshold_for_the_live_decision_and_the_record():
    for heard in (0.0, 3.0, 6.9, 6.95, 7.72):
        assert cs.opening_played_through(heard, CLIP, EXPECTED) == _heard(heard)


# ── the words that had played ───────────────────────────────────────────────

def test_cut_opening_text_is_whole_words_rounded_down():
    words = OPENING.split()
    for share in (0.13, 0.45, 0.7, 0.88):
        got = b.cut_opening_text(OPENING, share * CLIP, CLIP, EXPECTED).split()
        assert got == words[:len(got)] and 0 < len(got) < len(words), (share, got)
        # never more than played, and not much less
        assert len(spoken_key(" ".join(got))) <= share * len(spoken_key(OPENING)) + 1e-6
        nxt = words[:len(got) + 1]
        assert len(spoken_key(" ".join(nxt))) > share * len(spoken_key(OPENING))


def test_cut_opening_text_edges():
    assert b.cut_opening_text(OPENING, 0.0, CLIP, EXPECTED) == ""
    assert b.cut_opening_text("", 3.0, CLIP, EXPECTED) == ""
    assert b.cut_opening_text(OPENING, 0.05, CLIP, EXPECTED) == "", "half a word is not a word"
    assert b.cut_opening_text(OPENING, 99.0, CLIP, EXPECTED) == OPENING
    # without the clip the estimate is used: fewer words, never more
    by_clip = b.cut_opening_text(OPENING, 4.0, CLIP, EXPECTED)
    by_estimate = b.cut_opening_text(OPENING, 4.0, 0.0, EXPECTED)
    assert by_estimate and by_clip.startswith(by_estimate) and len(by_estimate) < len(by_clip)


# ── the note ────────────────────────────────────────────────────────────────

def test_the_note_quotes_the_question_and_keeps_its_names():
    t = b.opening_question_cue_text(QUESTION)
    assert t.startswith("[") and t.endswith("]")
    assert QUESTION in t and "Bihar Student Credit Card Scheme" in t
    # in full: a script's own short form of the question drops the scheme's name
    assert "in full, in your opening's own words" in t and "Say every name in it" in t
    assert "do not swap in a shorter form of the question" in t
    assert "a little shorter" not in t
    assert "has NOT heard that question" in t
    assert "Do not move on to your next question" in t
    assert "was NOT an answer" in t
    assert "respect that and do not ask it" in t, "a refusal over the opening is not asked again"
    assert "Do NOT introduce yourself again unless they ask who is calling" in t
    assert "has NOT heard who you are" not in t


def test_every_shape_of_the_note_ends_by_quoting_the_question_once_more():
    """A script may say "ask again shorter, in different words": the note's last
    words hold the question, quoted — after the cases in which it is NOT asked."""
    last = ('Otherwise your reply must contain that question in full, as quoted: "'
            + QUESTION + '"]')
    lead = "नमस्ते! मैं Test Institute, वाराणसी से आरुषि बोल रही हूँ।"
    shapes = [
        b.opening_question_cue_text(QUESTION),
        b.opening_question_cue_text(QUESTION, AGENT, INSTITUTE),
        b.opening_question_cue_text(QUESTION, AGENT, INSTITUTE, inbound=True),
        b.opening_question_cue_text(QUESTION, question_introduces=True),
        b.opening_question_cue_text(QUESTION, AGENT, INSTITUTE, question_introduces=True),
        b.opening_question_cue_text(QUESTION, lead_in=lead, lead_in_heard=True),
        b.opening_question_cue_text(QUESTION, lead_in=lead, lead_in_heard=False),
        b.opening_question_cue_text(QUESTION, lead_in="", lead_in_heard=True),
        b.opening_question_cue_text(QUESTION, lead_in="", lead_in_heard=False),
    ]
    assert len(set(shapes)) >= 6
    for t in shapes:
        assert t.endswith(last), t[-160:]
        assert t.count('"' + QUESTION + '"') == 2, "asked once, and said once more at the end"
        # the reminder is the last sentence: the "do not ask it" cases come before it
        assert (t.index("already answers it in so many words")
                < t.index("respect that and do not ask it. Otherwise")
                < t.rindex(QUESTION))
        assert t.count("[") == 1 and t.count("]") == 1
    # the question is written on one line, however the opening spaced it
    spaced = b.opening_question_cue_text("क्या आप  admission\nलेना चाहते हैं?")
    assert spaced.endswith('as quoted: "क्या आप admission लेना चाहते हैं?"]')


def test_the_combined_note_introduces_first_and_is_one_note():
    t = b.opening_question_cue_text(QUESTION, AGENT, INSTITUTE)
    assert t.startswith("[") and t.endswith("]") and t.count("[") == 1
    assert "has NOT heard who you are" in t and "has NOT heard the question" in t
    assert f"you are {AGENT}, calling from {INSTITUTE}" in t
    # Their question first (OPENING_QUESTION_CUT_CUE, in the same run, says so
    # too), then who we are, then ours.
    assert (t.index("if they asked you something other than who is calling, answer it first")
            < t.index("then say in ONE short sentence that you are") < t.index(QUESTION))
    assert "begin with" not in t
    assert "Do NOT introduce yourself again" not in t
    assert "you are calling from Other" in b.opening_question_cue_text(QUESTION, "", "Other")
    assert "Shiksha" not in t and "Kashi" not in t, "names come from the agent, never fixed"


# An agent whose NAME is a label and whose institute the opening does not spell
# (production's Kashi agent: "Bihar Lead Qualifier", "Kashi Institute of
# Technology"; the opening says "काशी Institute … से आरुषि"): by the audio.
LEAD_IN = "नमस्ते! मैं Test Institute, वाराणसी से आरुषि बोल रही हूँ।"


def test_the_lead_in_is_what_the_opening_says_before_its_question():
    assert b.opening_lead_in(OPENING, last_question_in(OPENING)) == LEAD_IN
    short = "नमस्ते, Test Institute से आरुषि। Bihar Student Credit Card Scheme से admission लेना है?"
    assert b.opening_lead_in(short, last_question_in(short)) == "नमस्ते, Test Institute से आरुषि।"
    only_q = "क्या मैं रवि जी से बात कर रही हूँ?"
    assert b.opening_lead_in(only_q, last_question_in(only_q)) == ""
    assert b.opening_lead_in(LEAD_IN, last_question_in(LEAD_IN)) == ""      # asks nothing
    assert b.opening_lead_in("", "") == ""


def test_the_lead_in_is_heard_once_its_last_word_has_played():
    def heard(share):
        return b.opening_lead_in_heard(OPENING, LEAD_IN, share * CLIP, CLIP, EXPECTED)
    assert not heard(0.1) and not heard(0.3)
    assert heard(0.45) and heard(0.7)
    # the same count as the record: heard exactly when the line shows it whole
    for share in (0.2, 0.35, 0.4, 0.42, 0.5):
        line = b.cut_opening_text(OPENING, share * CLIP, CLIP, EXPECTED)
        assert heard(share) == line.startswith(LEAD_IN), (share, line)
    assert b.opening_lead_in_heard(OPENING, "", 0.0, CLIP, EXPECTED), "nothing before the question"


def test_by_audio_only_the_question_is_owed_when_the_lead_in_had_played():
    t = b.opening_question_cue_text(QUESTION, lead_in=LEAD_IN, lead_in_heard=True)
    assert t.startswith("[") and t.endswith("]") and t.count("[") == 1
    assert "cut off inside its last question" in t and QUESTION in t
    # the first part is QUOTED as heard — whether it says who is calling is the
    # model's to read; the engine cannot tell for this agent, and does not claim it
    assert "has heard the part before it" in t and LEAD_IN in t
    assert t.index(LEAD_IN) < t.index("has NOT heard the question itself") < t.index(QUESTION)
    assert "Do not say that first part again (who is calling, if it says so) unless they ask" in t
    assert "has heard who you are" not in t and "has NOT heard who you are" not in t
    assert "respect that and do not ask it" in t and "Say every name in it" in t


def test_by_audio_an_early_cut_says_who_is_calling_in_the_openings_own_words():
    t = b.opening_question_cue_text(QUESTION, lead_in=LEAD_IN, lead_in_heard=False)
    assert t.startswith("[") and t.endswith("]") and t.count("[") == 1
    assert "cut off early" in t and LEAD_IN in t and QUESTION in t
    assert "has NOT heard all of its first part" in t and "has NOT heard the question it ends on" in t
    assert t.index(LEAD_IN) < t.index(QUESTION)
    assert "what that first part told them" in t
    assert "skip this if your answer has just said it" in t
    assert "respect that and do not ask it" in t
    assert "has heard the part before it" not in t
    # no lead-in (the opening is only its question): nothing came before it, so
    # the note says nothing about who is calling, heard or not
    for heard in (False, True):
        bare = b.opening_question_cue_text(QUESTION, lead_in="", lead_in_heard=heard)
        assert bare.startswith("[Your opening was cut off: the person has NOT heard the question it asks")
        assert QUESTION in bare and "respect that and do not ask it" in bare
        for claim in ("inside its last question", "cut off early", "first part", "who is calling",
                      "who you are"):
            assert claim not in bare, claim
    long_lead = "नमस्ते। " + "हम आपके बच्चे की पढ़ाई के बारे में बात करना चाहते हैं। " * 8
    for heard in (False, True):
        capped = b.opening_question_cue_text(QUESTION, lead_in=long_lead, lead_in_heard=heard)
        # (the bound holds the quoted question twice: asked, and said once more at the end)
        assert "…" in capped and long_lead.strip() not in capped and len(capped) < 1500


def test_the_old_question_cue_is_unchanged_and_the_opening_cues_never_say_carry_on():
    assert b.QUESTION_CUT_CUE == (
        "[They cut you off with a QUESTION. Answer that question first, directly, in one or "
        "two sentences. Do not go back to what you were saying and do not re-say the sentence "
        "they interrupted.]")
    for cue in (b.OPENING_QUESTION_CUT_CUE, b.OPENING_ACK_CUE, b.OPENING_WHO_CUE,
                b.OPENING_WHO_CUE_GENERAL):
        assert cue.startswith("[") and cue.endswith("]")
        assert "note above about your opening" in cue
        for bad in ("carry on", "NEXT step", "Do not go back", "never word for word",
                    "fresh, simpler words"):
            assert bad not in cue, (bad, cue)
    assert "your institute" in b.OPENING_WHO_CUE
    assert "your company" in b.OPENING_WHO_CUE_GENERAL and "institute" not in b.OPENING_WHO_CUE_GENERAL


def test_the_prompt_tells_the_model_the_note_is_not_a_restart():
    def prompt(opening):
        return b.build_system_prompt({"instituteName": INSTITUTE, "agent": {
            "name": AGENT, "systemPrompt": "Bot: hi. " * 80, "direction": "OUTBOUND",
            "openingLine": opening}})
    p = prompt(OPENING)
    assert "did NOT hear the question that opening ends on" in p
    assert "that is not a restart" in p
    plain = prompt("नमस्ते! मैं Test Institute से आरुषि बोल रही हूँ।")
    assert "did NOT hear the question" not in plain, "an opening that asks nothing has no such note"


def test_a_prompt_that_reads_the_opening_as_a_greeting_only_yields_to_the_note_too():
    """Production's Kashi agent: its name is a label and its institute is not
    spelt in the opening, so the prompt takes the "GREETING ONLY — introduce
    yourself in your very first reply" branch. The note must win there too."""
    def prompt(opening):
        return b.build_system_prompt({"instituteName": "Test Institute of Technology", "agent": {
            "name": "Lead Qualifier", "systemPrompt": "Bot: hi. " * 80, "direction": "OUTBOUND",
            "openingLine": opening}})
    spelt_otherwise = OPENING.replace("Test Institute", "टेस्ट Institute")
    p = prompt(spelt_otherwise)
    assert "a GREETING ONLY" in p
    assert "a bracketed note that says how much of that opening the person heard" in p
    assert p.count(
        " ONE exception: a bracketed note that says how much of that opening the person heard "
        "overrides this paragraph where the two differ: it decides which question you ask first "
        "and, when it speaks of who is calling, whether you say that. If the note says nothing "
        "about who is calling, introduce yourself as this paragraph says.") == 1
    assert "whether you say who is calling at all" not in p
    assert "how much of that opening" not in prompt("नमस्ते।"), "a bare greeting asks nothing"


# ── RunGuard: one note, before the caller's words ───────────────────────────

async def _noop_super(self, frame, direction):
    return None


class _Ctx:
    def __init__(self, messages):
        self.messages = list(messages)

    def get_messages(self):
        return self.messages

    def set_messages(self, messages):
        self.messages = list(messages)


def _guard(ctx, intro_cue=None, q_cue=None):
    d = dg.CallDiagnostics()
    seen = []

    async def _push(frame, direction=None):
        seen.append(type(frame).__name__)
    g = b.RunGuard(ctx, enabled=lambda: True, diag=d,
                   opening_pending=lambda: False, opening_coming=lambda: False,
                   intro_cue=intro_cue, opening_question_cue=q_cue)
    g.push_frame = _push
    g.create_task = lambda coro: asyncio.get_event_loop().create_task(coro)
    b.FrameProcessor.process_frame = _noop_super
    return g, seen, d


def _ctx(*caller):
    return _Ctx([{"role": "system", "content": "x"}, {"role": "assistant", "content": OPENING}]
                + [{"role": "user", "content": t} for t in caller])


@pytest.mark.asyncio
async def test_the_note_goes_before_the_callers_words_and_is_counted():
    from pipecat.frames.frames import LLMContextFrame
    note = b.opening_question_cue_text(QUESTION)
    asked = []

    def q(with_intro=False):
        asked.append(with_intro)
        return note
    ctx = _ctx("हाँ जी बोलिए।", b.OPENING_ACK_CUE)
    g, seen, d = _guard(ctx, q_cue=q)
    await g.process_frame(LLMContextFrame(ctx), D)
    assert seen == ["LLMContextFrame"]
    contents = [m["content"] for m in ctx.messages]
    assert contents == ["x", OPENING, note, "हाँ जी बोलिए।", b.OPENING_ACK_CUE]
    assert asked == [False]
    assert d.opening_question_cues == 1 and d.intro_cues == 0


@pytest.mark.asyncio
async def test_with_the_introduction_owed_too_the_run_carries_one_note_for_both():
    from pipecat.frames.frames import LLMContextFrame
    intro = b.intro_cue_text(AGENT, INSTITUTE)
    both = b.opening_question_cue_text(QUESTION, AGENT, INSTITUTE)
    ctx = _ctx("कौन बोल रहा है?")
    g, seen, d = _guard(ctx, intro_cue=lambda: intro,
                        q_cue=lambda with_intro=False: both if with_intro else "WRONG")
    await g.process_frame(LLMContextFrame(ctx), D)
    contents = [m["content"] for m in ctx.messages]
    assert contents == ["x", OPENING, both, "कौन बोल रहा है?"]
    assert intro not in contents, "two notes about one opening"
    assert d.opening_question_cues == 1 and d.intro_cues == 1


@pytest.mark.asyncio
async def test_a_later_note_replaces_every_earlier_note_about_the_opening():
    from pipecat.frames.frames import LLMContextFrame
    intro = b.intro_cue_text(AGENT, INSTITUTE)
    both = b.opening_question_cue_text(QUESTION, AGENT, INSTITUTE)
    only_q = b.opening_question_cue_text(QUESTION)
    state = {"intro": intro, "q": both}
    ctx = _ctx("Hello.")
    g, seen, d = _guard(ctx, intro_cue=lambda: state["intro"],
                        q_cue=lambda with_intro=False: state["q"])
    await g.process_frame(LLMContextFrame(ctx), D)
    # the reply introduced; the question is still unheard
    ctx.messages += [{"role": "assistant", "content": "जी, मैं आरुषि बोल रही हूँ।"},
                     {"role": "user", "content": "हाँ बोलिए।"}]
    state.update(intro="", q=only_q)
    await g.process_frame(LLMContextFrame(ctx), D)
    contents = [m["content"] for m in ctx.messages]
    assert both not in contents and intro not in contents, contents
    assert contents.count(only_q) == 1
    assert contents[-1] == "हाँ बोलिए।" and contents[-2] == only_q
    # …and when neither is due any more, nothing new is added
    ctx.messages += [{"role": "assistant", "content": QUESTION},
                     {"role": "user", "content": "हाँ लेना है।"}]
    state.update(q="")
    await g.process_frame(LLMContextFrame(ctx), D)
    assert [m["content"] for m in ctx.messages].count(only_q) == 1
    assert d.opening_question_cues == 2 and d.intro_cues == 1


@pytest.mark.asyncio
async def test_without_a_question_note_the_introduction_note_goes_as_before():
    from pipecat.frames.frames import LLMContextFrame
    intro = b.intro_cue_text(AGENT, INSTITUTE)
    ctx = _ctx("Hello.")
    g, seen, d = _guard(ctx, intro_cue=lambda: intro, q_cue=lambda with_intro=False: "")
    await g.process_frame(LLMContextFrame(ctx), D)
    assert [m["content"] for m in ctx.messages] == ["x", OPENING, intro, "Hello."]
    assert d.intro_cues == 1 and d.opening_question_cues == 0


@pytest.mark.asyncio
async def test_a_failing_question_note_never_costs_the_run_or_the_introduction():
    from pipecat.frames.frames import LLMContextFrame
    intro = b.intro_cue_text(AGENT, INSTITUTE)

    def boom(with_intro=False):
        raise RuntimeError("x")
    ctx = _ctx("Hello.")
    g, seen, d = _guard(ctx, intro_cue=lambda: intro, q_cue=boom)
    await g.process_frame(LLMContextFrame(ctx), D)
    assert seen == ["LLMContextFrame"]
    assert [m["content"] for m in ctx.messages] == ["x", OPENING, intro, "Hello."]


@pytest.mark.asyncio
async def test_a_guard_built_without_the_hook_behaves_as_before():
    from pipecat.frames.frames import LLMContextFrame
    ctx = _ctx("Hello.")
    g, seen, d = _guard(ctx)
    await g.process_frame(LLMContextFrame(ctx), D)
    assert seen == ["LLMContextFrame"]
    assert [m["content"] for m in ctx.messages] == ["x", OPENING, "Hello."]


# ── the turn-gate's cues must not say the opposite of the note ──────────────

class _Outcome:
    def __init__(self):
        self.corr = "test"
        self.transcript = []
        self.transfer_requested = False
        self.end_requested = False
        self.transfer_registered = False
        self.end_forced = False
        self.context = {}


class _Rec:
    def __init__(self):
        self.frames = []
        self.interruptions = 0

    def cues(self):
        return [m.get("content") or "" for f in self.frames
                for m in (getattr(f, "messages", None) or [])]


def _collector(rec, *, unheard, owed=False, resay=None, general=False, speaking=True):
    asked = []

    def q_unheard(cutting=False):
        asked.append(cutting)
        return unheard
    tc = b.TranscriptCollector(
        _Outcome(), lambda user=True: None,
        is_bot_speaking=lambda: speaking, fillers_armed=lambda: False,
        bot_stopped_t=lambda: 0.0, gate_enabled=lambda: True,
        interrupt_on_vad=lambda: True, filler_phrases=[],
        in_machine_window=lambda: False, reply_in_flight=lambda: False,
        bot_spoke_once=lambda: True, resay_opening=resay,
        opening_owed=lambda: owed, opening_question_unheard=q_unheard,
        general_agent=general)

    async def _push(frame, direction=None):
        rec.frames.append(frame)

    async def _broadcast():
        rec.interruptions += 1
    tc.push_frame = _push
    tc.broadcast_interruption = _broadcast
    return tc, asked


async def _feed(tc, text):
    from pipecat.frames.frames import TranscriptionFrame
    b.FrameProcessor.process_frame = _noop_super
    await tc.process_frame(TranscriptionFrame(text=text, user_id="u", timestamp="t"), D)


async def _no_resay(text, **kw):
    return False


@pytest.mark.asyncio
async def test_an_ack_that_cut_the_opening_before_its_question_is_not_told_to_carry_on():
    rec = _Rec()
    tc, _ = _collector(rec, unheard=True, resay=_no_resay)
    await _feed(tc, "Hello.")
    cues = rec.cues()
    assert b.OPENING_ACK_CUE in cues, cues
    assert not any("carry on" in c or "NEXT step" in c for c in cues), cues


@pytest.mark.asyncio
async def test_the_same_ack_mid_pitch_still_gets_the_carry_on_cue():
    rec = _Rec()
    tc, _ = _collector(rec, unheard=False, resay=_no_resay)
    await _feed(tc, "Hello.")
    cues = rec.cues()
    assert any("carry on" in c for c in cues), cues
    assert b.OPENING_ACK_CUE not in cues


@pytest.mark.asyncio
async def test_a_question_over_the_opening_is_answered_and_then_follows_the_note():
    rec = _Rec()
    tc, asked = _collector(rec, unheard=True, resay=_no_resay)
    await _feed(tc, "fees कितनी है?")
    cues = rec.cues()
    assert b.OPENING_QUESTION_CUT_CUE in cues and b.QUESTION_CUT_CUE not in cues, cues
    assert True in asked, "asked at the moment of the cut: the delivery still reads as playing"
    assert rec.interruptions == 1


@pytest.mark.asyncio
async def test_a_question_over_a_reply_gets_the_old_cue():
    rec = _Rec()
    tc, _ = _collector(rec, unheard=False, resay=_no_resay)
    await _feed(tc, "fees कितनी है?")
    cues = rec.cues()
    assert b.QUESTION_CUT_CUE in cues and b.OPENING_QUESTION_CUT_CUE not in cues, cues


@pytest.mark.asyncio
async def test_no_question_cue_while_the_opening_is_owed_and_about_to_be_said_again():
    """"fees कितनी है" without a "?" does not take over the opening, so the
    opening is re-said — the cue on top ran the model as well: the opening
    and a reply back to back, 11.4 s of unbroken bot audio in the timing sim."""
    from app.turntake import is_question, takes_over_opening
    text = "fees कितनी है"
    assert is_question(text) and not takes_over_opening(text)
    resaid = []

    async def resay(t, **kw):
        resaid.append(t)
        return True
    rec = _Rec()
    tc, _ = _collector(rec, unheard=True, owed=True, resay=resay)
    await _feed(tc, text)
    assert resaid == [text]
    assert not any("QUESTION" in c for c in rec.cues()), rec.cues()
    # …but a real question ("?") takes over: it is answered, with the cue.
    rec2 = _Rec()
    tc2, _ = _collector(rec2, unheard=True, owed=True, resay=_no_resay)
    await _feed(tc2, "fees कितनी है?")
    assert b.OPENING_QUESTION_CUT_CUE in rec2.cues()


@pytest.mark.asyncio
@pytest.mark.parametrize("general", [False, True])
async def test_who_is_calling_over_an_unheard_question_defers_to_the_note(general):
    rec = _Rec()
    tc, asked = _collector(rec, unheard=True, resay=_no_resay, general=general, speaking=False)
    tc._reply_in_flight = lambda: False
    await _feed(tc, "आप कौन बोल रहे हैं?")
    want = b.OPENING_WHO_CUE_GENERAL if general else b.OPENING_WHO_CUE
    assert want in rec.cues(), rec.cues()
    assert not any("never word for word" in c for c in rec.cues())
    assert True in asked, "asked at the moment of the cut: the delivery still reads as playing"
    rec2 = _Rec()
    tc2, _ = _collector(rec2, unheard=False, resay=_no_resay, general=general, speaking=False)
    tc2._reply_in_flight = lambda: False
    await _feed(tc2, "आप कौन बोल रहे हैं?")
    assert (b.WHO_CUE_GENERAL if general else b.WHO_CUE) in rec2.cues(), rec2.cues()


@pytest.mark.asyncio
async def test_a_collector_built_without_the_hook_behaves_as_before():
    rec = _Rec()
    tc = b.TranscriptCollector(
        _Outcome(), lambda user=True: None,
        is_bot_speaking=lambda: True, fillers_armed=lambda: False,
        bot_stopped_t=lambda: 0.0, gate_enabled=lambda: True,
        interrupt_on_vad=lambda: True, filler_phrases=[],
        in_machine_window=lambda: False, reply_in_flight=lambda: False,
        bot_spoke_once=lambda: True, resay_opening=_no_resay)

    async def _push(frame, direction=None):
        rec.frames.append(frame)

    async def _broadcast():
        rec.interruptions += 1
    tc.push_frame, tc.broadcast_interruption = _push, _broadcast
    await _feed(tc, "fees कितनी है?")
    assert b.QUESTION_CUT_CUE in rec.cues()


# ── the switch ──────────────────────────────────────────────────────────────

def test_the_switch_is_on_by_default_and_can_be_turned_off(monkeypatch):
    from app.config import Settings
    monkeypatch.delenv("OPENING_QUESTION_CUE", raising=False)
    assert Settings().opening_question_cue is True
    monkeypatch.setenv("OPENING_QUESTION_CUE", "0")
    assert Settings().opening_question_cue is False
    monkeypatch.setenv("OPENING_QUESTION_CUE", "1")
    assert Settings().opening_question_cue is True


# ── diagnostics: the clip's real length, and the counters ───────────────────

def test_the_cached_openings_real_length_is_kept_and_only_the_openings():
    d = dg.CallDiagnostics()
    d.opening_cache_text = OPENING
    d.note_cached_clip("बहुत अच्छा।", 900)
    assert not d.opening_clip_ms
    d.note_cached_clip(OPENING, 7720)
    assert d.opening_clip_ms == 7720
    d.note_cached_clip("बहुत अच्छा।", 900)
    assert d.opening_clip_ms == 7720


def test_the_counters_reach_the_health_payload():
    d = dg.CallDiagnostics()
    d.opening_question_unheard = 1
    d.bump("opening_question_cues", 2)
    d.opening_cut_how = "cut"
    p = dg.to_payload(d)
    assert p["turnTaking"]["openingQuestionUnheard"] == 1
    assert p["turnTaking"]["openingQuestionCues"] == 2
    assert p["setup"]["openingCut"] == "cut"


def test_a_cache_hit_reports_the_clip_length_to_the_calls_diagnostics():
    from app import ttscache
    src = inspect.getsource(ttscache)
    assert '_bump("note_cached_clip", norm, entry.duration_ms)' in src


# ── the report: a cut opening is a line again ───────────────────────────────

def _timed(*lines):
    """A TimedTranscript with given (role, text, t) lines."""
    tr = b.TimedTranscript()
    for role, text, t in lines:
        e = {"role": role, "text": text}
        tr.append(e)
        tr._stamps[id(e)] = [t, t + 1.0]
    return tr


def _out(transcript, cut=None, agent=None):
    return SimpleNamespace(corr="c", transcript=transcript, opening_cut=cut,
                           context={"agent": agent or {"dispositions": ["Interested", "Not_Interested"]}})


CUT = {"text": "नमस्ते! मैं Test Institute, वाराणसी से आरुषि बोल रही हूँ। क्या आप Bihar",
       "t": 0.9, "te": 6.3, "how": "cut"}


def test_without_a_cut_opening_the_transcript_is_the_same_object():
    tr = [{"role": "user", "text": "Hello"}]
    assert rpt.transcript_with_cut_opening(_out(tr)) is tr
    assert rpt.transcript_with_cut_opening(SimpleNamespace(corr="c", transcript=tr)) is tr
    for bad in ({}, {"text": ""}, {"text": "   "}, "x", 3, {"how": "cut"}):
        assert rpt.transcript_with_cut_opening(_out(tr, bad)) is tr, bad


def test_the_cut_opening_is_merged_in_time_order_with_its_times():
    tr = _timed(("user", "Hello", 0.3), ("user", "हाँ जी बोलिए।", 5.9),
                ("assistant", "आप कौन सा course करना चाहते हैं?", 8.0))
    merged = rpt.transcript_with_cut_opening(_out(tr, CUT))
    assert merged is not tr and len(tr) == 3, "the live transcript must not change"
    assert [e["text"][:6] for e in merged] == ["Hello", "नमस्ते", "हाँ जी", "आप कौन"]
    line = merged[1]
    assert line["role"] == "assistant"
    assert line["text"] == CUT["text"] + " … [cut off here]"
    assert not line["text"].startswith("["), "a line starting with [ reads as a synthetic cue"
    assert merged.marked
    turns = rpt.transcript_turns(merged)
    assert [(t["t"], t["te"]) for t in turns][1] == (0.9, 6.3)
    assert turns[0]["t"] == 0.3 and turns[2]["t"] == 5.9
    assert "[cut off here]" in rpt._transcript_text(merged)


def test_a_hang_up_during_the_opening_says_so():
    tr = _timed()
    merged = rpt.transcript_with_cut_opening(_out(tr, {**CUT, "how": "hangup"}))
    assert [e["text"] for e in merged] == [CUT["text"] + " … [the call ended here]"]
    assert merged.marked


def test_an_opening_cut_in_its_last_instant_is_recorded_as_said():
    tr = _timed(("user", "हाँ।", 7.9))
    merged = rpt.transcript_with_cut_opening(_out(tr, {"text": OPENING, "t": 0.8, "te": 7.7, "how": "said"}))
    assert merged[0] == {"role": "assistant", "text": OPENING}
    assert not merged.marked


def test_a_plain_list_or_missing_times_puts_the_line_first():
    tr = [{"role": "user", "text": "हाँ जी बोलिए।"}]
    merged = rpt.transcript_with_cut_opening(_out(tr, CUT))
    assert [e["role"] for e in merged] == ["assistant", "user"]
    turns = rpt.transcript_turns(merged)
    assert turns[0].get("t") == CUT["t"], "the cut line brings its own time"
    assert "t" not in turns[1], "a plain list has no stamps: no times"
    timed = _timed(("user", "हाँ जी बोलिए।", 5.9))
    merged = rpt.transcript_with_cut_opening(_out(timed, {**CUT, "t": None, "te": None}))
    assert [e["role"] for e in merged] == ["assistant", "user"]
    assert "t" not in rpt.transcript_turns(merged)[0]


def _analysis(monkeypatch, outcome, answer=None):
    s = dataclasses.replace(rpt.get_settings(), llm_provider="sarvam", llm_fallback_provider="",
                            report_vertex_fallback=False)
    monkeypatch.setattr(rpt, "get_settings", lambda: s)
    prompts = []

    async def fake(s_, base_url, api_key, model, prompt, corr):
        prompts.append(prompt)
        return answer or {"disposition": "Interested", "summary": "ok"}
    monkeypatch.setattr(rpt, "_analysis_request", fake)
    out = asyncio.run(rpt._analyze(outcome))
    return out, prompts


def test_the_judge_reads_the_cut_opening_and_is_told_what_it_means(monkeypatch):
    tr = _timed(("user", "हाँ जी बोलिए।", 5.9),
                ("assistant", "आप कौन सा course करना चाहते हैं?", 8.0), ("user", "BCA", 12.0))
    out, prompts = _analysis(monkeypatch, _out(tr, CUT))
    assert prompts, "the analysis was not asked"
    p = prompts[0]
    assert CUT["text"] + " … [cut off here]" in p
    assert "NOTE on the transcript" in p and "did NOT hear the rest of it" in p
    assert p.index("NOTE on the transcript") < p.index(CUT["text"])
    assert len(tr) == 3


def test_no_note_for_the_judge_without_a_cut_or_when_it_was_said_in_full(monkeypatch):
    tr = _timed(("assistant", OPENING, 0.5), ("user", "हाँ लेना है", 9.0))
    _, prompts = _analysis(monkeypatch, _out(tr))
    assert "NOTE on the transcript" not in prompts[0] and "[cut off here]" not in prompts[0]
    tr2 = _timed(("user", "हाँ लेना है", 8.0))
    _, prompts = _analysis(monkeypatch, _out(tr2, {"text": OPENING, "t": 0.8, "te": 7.7, "how": "said"}))
    assert OPENING in prompts[0]
    assert "NOTE on the transcript" not in prompts[0] and "[cut off here]" not in prompts[0]


def test_an_opening_nobody_answered_is_still_no_conversation(monkeypatch):
    out, prompts = _analysis(monkeypatch, _out(_timed(), {**CUT, "how": "hangup"}))
    assert prompts == [], "the model was asked about a call with no caller words"
    assert out["summary"] == "No conversation captured."
