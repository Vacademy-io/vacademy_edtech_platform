"""The turn-gate and RunGuard around a cut opening: which cue travels with the
note, which run carries it, and what is said when a re-say is no longer left
(review of 2026-12-25). The decision itself: test_opening_note.py."""
import pytest

import app.bot as b
from tests.test_opening_question import (AGENT, D, INSTITUTE, OPENING, QUESTION, _Outcome, _Rec,
                                         _ctx, _feed, _guard, _no_resay)

NOTE = b.opening_question_cue_text(QUESTION)
BOTH = b.opening_question_cue_text(QUESTION, AGENT, INSTITUTE)


def _gate(rec, *, unheard=True, owed=False, resay=_no_resay, speaking=True, **kw):
    tc = b.TranscriptCollector(
        _Outcome(), lambda user=True: None,
        is_bot_speaking=lambda: speaking, fillers_armed=lambda: False,
        bot_stopped_t=lambda: 0.0, gate_enabled=lambda: True,
        interrupt_on_vad=lambda: True, filler_phrases=[],
        in_machine_window=lambda: False, reply_in_flight=lambda: False,
        bot_spoke_once=lambda: True, resay_opening=resay, opening_owed=lambda: owed,
        opening_question_unheard=lambda cutting=False: unheard, **kw)

    async def _push(frame, direction=None):
        rec.frames.append(frame)

    async def _broadcast():
        rec.interruptions += 1
    tc.push_frame, tc.broadcast_interruption = _push, _broadcast
    return tc


# ── a question over an opening that cannot be said again ────────────────────

@pytest.mark.asyncio
@pytest.mark.parametrize("left", [True, False])
@pytest.mark.parametrize("unheard,cue", [(True, b.OPENING_QUESTION_CUT_CUE),
                                         (False, b.QUESTION_CUT_CUE)])
async def test_the_question_cue_waits_for_a_re_say_only_while_one_is_left(left, unheard, cue):
    rec = _Rec()
    tc = _gate(rec, unheard=unheard, owed=True, opening_resay_left=lambda: left)
    await _feed(tc, "fees कितनी है")
    assert (cue in rec.cues()) == (not left), rec.cues()


# ── "hello" twice: the audio check, not the question ────────────────────────

def test_the_audio_check_cue_reads_as_it_always_did():
    assert b.AUDIO_CHECK_CUE == (
        "[They have said hello twice now — they are not hearing you properly. Say ONE short "
        "sentence asking whether they can hear you, then stop. Do NOT repeat your question, do "
        "NOT restart your pitch, do NOT re-greet.]")


@pytest.mark.asyncio
async def test_the_second_hello_sends_the_audio_check_cue():
    rec = _Rec()
    tc = _gate(rec)
    await _feed(tc, "Hello?")
    assert rec.cues()[-1] == b.OPENING_ACK_CUE
    tc._last_text_t -= 10                       # not the 4 s dedupe
    await _feed(tc, "Hello.")
    assert rec.cues()[-1] == b.AUDIO_CHECK_CUE


def _asking_guard(ctx, note=NOTE, intro=None):
    asked, checks = [], []

    def q(with_intro=False):
        asked.append(with_intro)
        return note
    g, seen, d = _guard(ctx, intro_cue=intro, q_cue=q)
    g._on_line_check = lambda: checks.append(1)
    return g, seen, d, asked, checks


async def _run(g, ctx):
    from pipecat.frames.frames import LLMContextFrame
    await g.process_frame(LLMContextFrame(ctx), D)


@pytest.mark.asyncio
async def test_the_audio_check_run_carries_no_note_and_the_run_after_does():
    ctx = _ctx("Hello?", b.OPENING_ACK_CUE)
    g, seen, d, asked, checks = _asking_guard(ctx)
    await _run(g, ctx)
    assert NOTE in [m["content"] for m in ctx.messages] and d.opening_question_cues == 1
    # that reply was cut before a sound by the second hello
    ctx.messages += [{"role": "user", "content": "Hello."},
                     {"role": "user", "content": b.AUDIO_CHECK_CUE}]
    await _run(g, ctx)
    contents = [m["content"] for m in ctx.messages]
    assert NOTE not in contents, "'ask it in full' and 'do NOT repeat your question' in one run"
    assert contents[-1] == b.AUDIO_CHECK_CUE and "Hello?" in contents and OPENING in contents
    assert len(asked) == 1 and d.opening_question_cues == 1, "neither added nor counted"
    assert checks == [1] and seen == ["LLMContextFrame"] * 2, "the run itself still goes"
    ctx.messages += [{"role": "assistant", "content": "क्या मेरी आवाज़ आ रही है?"},
                     {"role": "user", "content": "हाँ, बोलिए।"}]
    await _run(g, ctx)
    assert [m["content"] for m in ctx.messages][-2:] == [NOTE, "हाँ, बोलिए।"]
    assert d.opening_question_cues == 2 and checks == [1]


@pytest.mark.asyncio
async def test_the_introduction_note_still_goes_with_an_audio_check():
    """As before this change: only the QUESTION waits."""
    intro = b.intro_cue_text(AGENT, INSTITUTE)
    ctx = _ctx("Hello.", b.AUDIO_CHECK_CUE)
    g, seen, d, asked, _ = _asking_guard(ctx, BOTH, intro=lambda: intro)
    await _run(g, ctx)
    contents = [m["content"] for m in ctx.messages]
    assert intro in contents and BOTH not in contents and asked == []
    assert d.intro_cues == 1 and d.opening_question_cues == 0


@pytest.mark.asyncio
async def test_an_audio_check_no_one_answered_does_not_travel_with_the_note():
    """Superseded before a sound by the caller's next words: the note says "ask
    that question", the left-behind check "do NOT repeat your question"."""
    ctx = _ctx("Hello.", b.AUDIO_CHECK_CUE, "हाँ जी सुन रहा हूँ बताइए")
    g, seen, d, asked, checks = _asking_guard(ctx)
    await _run(g, ctx)
    assert [m["content"] for m in ctx.messages][2:] == [NOTE, "Hello.", "हाँ जी सुन रहा हूँ बताइए"]
    # one that was played and answered is history
    ctx = _ctx("Hello.", b.AUDIO_CHECK_CUE)
    ctx.messages += [{"role": "assistant", "content": "क्या मेरी आवाज़ आ रही है?"},
                     {"role": "user", "content": "हाँ, बोलिए।"}]
    g, seen, d, asked, checks = _asking_guard(ctx)
    await _run(g, ctx)
    assert [m["content"] for m in ctx.messages][2:] == [
        "Hello.", b.AUDIO_CHECK_CUE, "क्या मेरी आवाज़ आ रही है?", NOTE, "हाँ, बोलिए।"]


@pytest.mark.asyncio
async def test_without_a_question_note_a_left_behind_audio_check_stays_as_before():
    intro = b.intro_cue_text(AGENT, INSTITUTE)
    ctx = _ctx("Hello.", b.AUDIO_CHECK_CUE, "हाँ जी बताइए")
    g, seen, d, asked, _ = _asking_guard(ctx, note="", intro=lambda: intro)
    await _run(g, ctx)
    assert [m["content"] for m in ctx.messages][2:] == [
        intro, "Hello.", b.AUDIO_CHECK_CUE, "हाँ जी बताइए"]


# ── a line check of ours was answered: that is not the opening's question ───

NUDGE = "हेलो? क्या आप मुझे सुन पा रहे हैं?"
# As HEAD (0282f79569) sends them.
ANSWER_HELD_TAIL = (
    "[That was their ANSWER to the question you had just asked — respond to that answer only. "
    "Do not finish, repeat or rephrase the question, and do not say their answer back to them.]")
ANSWER_AFTER = (
    "[That was their ANSWER to the question you had just finished asking — respond to that "
    "answer only. Do NOT ask that question again, do not rephrase it as a check, and do not say "
    "their answer back to them: go straight to your next line. Do not carry on with your "
    "script. If they agreed to a callback or asked to end, close politely.]")


class _Ducked:
    def is_ducked(self):
        return True

    def has_pending_audio(self):
        return True


async def _after_our_question(text, question, *, unheard, ducked=False, **kw):
    """`text` right after `question` of ours played; (messages, run_llm) sent."""
    rec = _Rec()
    tc = _gate(rec, unheard=unheard, **kw)
    if unheard == "cutting":            # true only when asked "at the moment of the cut"
        tc._opening_q_unheard = lambda cutting=False: cutting
    tc._outcome.transcript.append({"role": "assistant", "text": question})
    if ducked:
        async def absorb(_text):
            pass
        tc._duck, tc._on_absorb = _Ducked(), absorb
    await _feed(tc, text)
    return [(m["content"], f.run_llm) for f in rec.frames
            for m in (getattr(f, "messages", None) or [])], rec


@pytest.mark.asyncio
@pytest.mark.parametrize("ducked,answer", [(True, ANSWER_HELD_TAIL), (False, ANSWER_AFTER)])
async def test_that_was_their_answer_does_not_travel_with_the_note(ducked, answer):
    got, rec = await _after_our_question("हाँ जी", NUDGE, unheard=True, ducked=ducked)
    assert got == [("हाँ जी", None), (b.OPENING_ACK_CUE, True)]
    assert rec.interruptions == int(ducked), "the interruption itself does not change"
    # no note due: what HEAD sends, byte for byte
    got, rec = await _after_our_question("हाँ जी", QUESTION, unheard=False, ducked=ducked)
    assert got == [("हाँ जी", None), (answer, True)]
    assert rec.interruptions == int(ducked)


@pytest.mark.asyncio
async def test_hello_over_our_question_follows_the_note_while_one_is_due():
    from app.turntake import presence_cue
    for unheard in (True, "cutting"):
        got, _ = await _after_our_question("Hello?", NUDGE + " " + QUESTION, unheard=unheard)
        assert got == [("Hello?", None), (b.OPENING_ACK_CUE, True)]
    got, _ = await _after_our_question("Hello?", QUESTION, unheard=False)
    assert got == [("Hello?", None), (presence_cue(QUESTION), True)]


@pytest.mark.asyncio
async def test_hello_hello_on_a_quiet_line_adds_nothing_while_a_note_is_due():
    """The run that follows carries the note: "in full" — presence_cue says
    "shorter and in simpler, different words" of the same question."""
    from app.turntake import presence_cue
    for unheard in (True, "cutting"):
        got, rec = await _after_our_question("Hello? Hello?", OPENING, unheard=unheard,
                                             speaking=False)
        assert got == []
        assert [f.text for f in rec.frames if hasattr(f, "text")] == ["Hello? Hello?"], \
            "their words still go: they start the run"
    got, _ = await _after_our_question("Hello? Hello?", OPENING, unheard=False, speaking=False)
    assert got == [(presence_cue(QUESTION), None)]


# ── a hold or IVR that took the opening ─────────────────────────────────────

@pytest.mark.asyncio
@pytest.mark.parametrize("unheard_hold,resays,told", [
    (True, False, 1),       # they asked something: no re-say, nothing was heard
    (True, True, 0),        # "Hello.": the opening is said again (resaid(force))
    (False, False, 0)])     # an ordinary hold: what they heard, they heard
async def test_a_hold_that_took_the_opening_is_reported_when_no_re_say_follows(
        unheard_hold, resays, told):
    import time
    calls = []

    async def resay(text, **kw):
        return resays
    rec = _Rec()
    tc = _gate(rec, resay=resay, speaking=False, opening_heard_by_machine=lambda: calls.append(1))
    tc._hold_since = tc._hold_line_t = time.time() - 6
    tc._hold_unheard = unheard_hold
    await _feed(tc, "Hello." if resays else "किस बारे में बात करनी है?")
    assert len(calls) == told
    if told:
        assert b.HOLD_FIRST_CUE in rec.cues()


@pytest.mark.asyncio
@pytest.mark.parametrize("general", [False, True])
async def test_the_back_from_hold_cue_follows_the_direction_of_the_call(general):
    import time

    async def cue(hold_unheard=True, **kw):
        rec = _Rec()
        tc = _gate(rec, speaking=False, general_agent=general, **kw)
        tc._hold_since = tc._hold_line_t = time.time() - 6
        tc._hold_unheard = hold_unheard
        await _feed(tc, "किस बारे में बात करनी है?")
        return rec.cues()[0]
    outbound = b.HOLD_FIRST_CUE_GENERAL if general else b.HOLD_FIRST_CUE
    assert await cue() == outbound and await cue(inbound=False) == outbound
    got = await cue(inbound=True)
    who = "your name and your company, as your instructions name it" if general else \
        "your name and your institute"
    assert got == ("[A person has just come on the line after a recorded hold/queue message. "
                   "They have NOT heard anything you said before. Answer what they say first, "
                   f"then introduce yourself briefly — {who} — and ask how you can help.]")
    # they had heard us before the hold: the same cue both ways
    assert await cue(False, inbound=True) == await cue(False) == b.HOLD_RESUME_CUE


def test_the_outbound_back_from_hold_cues_are_what_they_were():
    head = ("[A person has just come on the line after a recorded hold/queue message. They have "
            "NOT heard anything you said before. Answer what they say first, then introduce "
            "yourself briefly — your name, your ")
    assert b.HOLD_FIRST_CUE == head + "institute and why you are calling.]"
    assert b.HOLD_FIRST_CUE_GENERAL == head + (
        "company as your instructions name it, and why you are calling, only as your "
        "instructions or their enquiry give it; if neither gives a reason, do not make one up — "
        "ask if it is a good time to talk.]")


# ── "who is calling?" on a call THEY placed ─────────────────────────────────

@pytest.mark.asyncio
@pytest.mark.parametrize("general", [False, True])
async def test_the_who_cue_follows_the_direction_of_the_call(general):
    async def cue(**kw):
        rec = _Rec()
        await _feed(_gate(rec, unheard=False, speaking=False, general_agent=general, **kw),
                    "आप कौन बोल रहे हैं?")
        return next(c for c in rec.cues() if "asked who is calling" in c)
    outbound = b.WHO_CUE_GENERAL if general else b.WHO_CUE
    assert await cue() == outbound and await cue(inbound=False) == outbound
    got = await cue(inbound=True)
    assert "SECOND: ask how you can help. " in got
    assert "you called" not in got and "good time" not in got
    # nothing else differs from the outbound one
    at, end = outbound.index("SECOND:"), outbound.index("Nothing before")
    assert got == outbound[:at] + "SECOND: ask how you can help. " + outbound[end:]


@pytest.mark.asyncio
@pytest.mark.parametrize("general", [False, True])
async def test_the_who_cue_over_an_unheard_opening_is_the_same_both_ways(general):
    rec = _Rec()
    await _feed(_gate(rec, speaking=False, general_agent=general, inbound=True),
                "आप कौन बोल रहे हैं?")
    want = b.OPENING_WHO_CUE_GENERAL if general else b.OPENING_WHO_CUE
    assert want in rec.cues() and "you called" not in want and "good time" not in want


def test_outbound_texts_are_what_they_were():
    assert b.WHO_CUE == (
        "[They asked who is calling. FIRST sentence: your name and your institute. SECOND: one "
        "short line on why you called. Nothing before that — no filler, no question. If you "
        "then ask your question again, say it in fresh, simpler words — never word for word.]")
    assert "SECOND: one short line on why you called — only the reason" in b.WHO_CUE_GENERAL
    for args, who in (((AGENT, INSTITUTE), f"you are {AGENT}, calling from {INSTITUTE}"),
                      ((AGENT, ""), f"you are {AGENT}"),
                      (("", INSTITUTE), f"you are calling from {INSTITUTE}")):
        assert b.intro_cue_text(*args) == (
            "[The person has NOT heard who you are — your opening never reached them, whatever "
            f"your history shows. Begin with ONE short sentence saying {who}, in the language of "
            "the call, then reply to what they said.]")


def test_on_an_inbound_call_the_notes_do_not_say_we_are_calling():
    assert f"saying you are {AGENT} from {INSTITUTE}, in" in b.intro_cue_text(
        AGENT, INSTITUTE, inbound=True)
    assert f"saying you are from {INSTITUTE}, in" in b.intro_cue_text("", INSTITUTE, inbound=True)
    assert f"saying you are {AGENT}, in" in b.intro_cue_text(AGENT, "", inbound=True)
