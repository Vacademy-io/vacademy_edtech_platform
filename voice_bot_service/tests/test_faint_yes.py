"""A "हाँ" no voice stood behind is asked for again, not taken as consent.

Call 5d87619d (Kashi Institute, 2026-12-04): after "…admission लेना चाहते हैं?"
a sound 15 dB under the caller's own voice, with no VAD onset, came back from
Sarvam as "जी।" — and "बहुत अच्छा" took it as yes. 6 h of Kashi calls: 159 of
549 bare yes finals had no VAD behind them; on the recordings about two in
three of those were not the caller (faint background, unvoiced noise).

And over a reply, only a bare yes is declared THE answer: "नमस्कार।" or "हम्म।"
absorbed over the question no longer reach the model as "that is their
ANSWER… do not ask the question again".
"""
import asyncio
import time

import numpy as np
import pytest
from pipecat.frames.frames import (LLMMessagesAppendFrame, TranscriptionFrame,
                                   VADUserStartedSpeakingFrame, VADUserStoppedSpeakingFrame)

import app.bot as b
from app.caller_audio import CallerAudio

D = b.FrameDirection.DOWNSTREAM
UP = b.FrameDirection.UPSTREAM
QUESTION = "क्या आप Bihar Student Credit Card Scheme से college में admission लेना चाहते हैं?"

SR = 8000
HOP = 160


# ── voice_evidence (pure) ──────────────────────────────────────────────────

def _voice(secs, amp, f0=140.0):
    t = np.arange(int(secs * SR)) / SR
    x = sum(np.sin(2 * np.pi * f0 * k * t) / k for k in range(1, 6))
    return (amp * x / np.max(np.abs(x))).astype(np.float32)


def _noise(secs, amp=20.0, seed=0):
    return np.random.default_rng(seed).normal(0, amp, int(secs * SR)).astype(np.float32)


class Leg:
    def __init__(self):
        self.a, self.t = CallerAudio(), 1000.0

    def feed(self, x, bot=False):
        for i in range(0, len(x) - HOP + 1, HOP):
            self.t += HOP / SR
            self.a.add(np.clip(x[i:i + HOP], -32768, 32767).astype(np.int16).tobytes(),
                       SR, self.t, bot)
        return self.t

    def quiet(self, secs, bot=False):
        return self.feed(_noise(secs, seed=int(self.t * 10) % 997), bot)


def _caller_spoke(leg):
    leg.quiet(0.6)
    leg.feed(_voice(0.8, 3000) + _noise(0.8))        # their own speech, ~70 dB
    leg.quiet(0.8)
    leg.quiet(3.0, bot=True)                          # our question
    leg.quiet(1.0)


def test_faint_voice_after_the_caller_spoke_is_faint():
    """5d87619d shape: a voice ~15+ dB under the caller's own."""
    leg = Leg()
    _caller_spoke(leg)
    t0 = leg.t
    leg.feed(_voice(0.3, 400) + _noise(0.3))
    t1 = leg.quiet(0.2)
    assert leg.a.voice_evidence(t0, t1) == "faint"


def test_their_own_voice_is_loud():
    leg = Leg()
    _caller_spoke(leg)
    t0 = leg.t
    leg.feed(_voice(0.25, 3000) + _noise(0.25))
    t1 = leg.quiet(0.2)
    assert leg.a.voice_evidence(t0, t1) == "loud"


def test_loud_but_pitchless_noise_is_faint():
    leg = Leg()
    _caller_spoke(leg)
    t0 = leg.t
    leg.feed(_noise(0.3, amp=3000, seed=5))
    t1 = leg.quiet(0.2)
    assert leg.a.voice_evidence(t0, t1) == "faint"


def test_silence_is_faint():
    leg = Leg()
    _caller_spoke(leg)
    t0 = leg.t
    t1 = leg.quiet(1.0)
    assert leg.a.voice_evidence(t0, t1) == "faint"


def test_first_sound_cannot_vouch_for_itself():
    """Nothing heard from the caller yet: a quiet first voice is faint, a
    normal one is loud — the sound being judged never sets its own bar."""
    leg = Leg()
    leg.quiet(1.0)
    leg.quiet(3.0, bot=True)
    leg.quiet(1.0)
    t0 = leg.t
    leg.feed(_voice(0.3, 500) + _noise(0.3))          # ~53 dB
    t1 = leg.quiet(0.2)
    assert leg.a.voice_evidence(t0, t1) == "faint"

    leg2 = Leg()
    leg2.quiet(1.0)
    leg2.quiet(3.0, bot=True)
    leg2.quiet(1.0)
    t0 = leg2.t
    leg2.feed(_voice(0.3, 3000) + _noise(0.3))        # ~70 dB
    t1 = leg2.quiet(0.2)
    assert leg2.a.voice_evidence(t0, t1) == "loud"


# ── the turn-gate ──────────────────────────────────────────────────────────

class _Outcome:
    def __init__(self):
        self.corr = "test"
        self.transcript = []
        self.transfer_requested = False
        self.end_requested = False
        self.transfer_registered = False
        self.context = {}


async def _noop_super(self, frame, direction):
    return None


@pytest.fixture(autouse=True)
def _bare_processor(monkeypatch):
    monkeypatch.setattr(b.FrameProcessor, "process_frame", _noop_super)


def _gate(evidence="faint", handled=True, speaking=False, last=QUESTION):
    frames, asked = [], []

    async def on_unclear_yes(text):
        asked.append(text)
        return handled

    tc = b.TranscriptCollector(
        _Outcome(), lambda user=True: None,
        is_bot_speaking=lambda: speaking,
        fillers_armed=lambda: False, bot_stopped_t=lambda: 0.0,
        bot_started_t=lambda: time.time() - 4.0,
        gate_enabled=lambda: True, filler_phrases=[], in_machine_window=lambda: False,
        reply_in_flight=lambda: False, bot_spoke_once=lambda: True,
        ack_answer_window_secs=3.0,
        voice_evidence=lambda t0, t1: evidence, on_unclear_yes=on_unclear_yes)

    async def _push(frame, direction=None):
        frames.append(frame)

    tc.push_frame = _push
    tc.create_task = lambda coro: asyncio.get_event_loop().create_task(coro)
    tc._outcome.transcript.append({"role": "assistant", "text": last})
    return tc, frames, asked


async def _final(tc, text):
    await tc.process_frame(TranscriptionFrame(text=text, user_id="u", timestamp="t"), D)


def _forwarded(frames, text):
    return any(isinstance(f, TranscriptionFrame) and f.text == text for f in frames)


async def test_yes_with_no_voice_behind_it_is_asked_again():
    """5d87619d: no VAD onset, nothing near the caller's level -> re-ask."""
    tc, frames, asked = _gate()
    await _final(tc, "जी।")
    assert asked == ["जी।"]
    assert not _forwarded(frames, "जी।"), "a faint 'जी' reached the model as yes"
    assert {"role": "user", "text": "जी।"} not in tc._outcome.transcript


async def test_yes_the_vad_heard_goes_through():
    tc, frames, asked = _gate()
    await tc.process_frame(VADUserStartedSpeakingFrame(), UP)
    await asyncio.sleep(0.05)
    await tc.process_frame(VADUserStoppedSpeakingFrame(), UP)
    await _final(tc, "हाँ।")
    assert asked == []
    assert _forwarded(frames, "हाँ।")


async def test_yes_in_their_own_voice_goes_through():
    """A short real "हाँ" the VAD missed (cc6ab572) is still an answer."""
    tc, frames, asked = _gate(evidence="loud")
    await _final(tc, "हाँ।")
    assert asked == []
    assert _forwarded(frames, "हाँ।")


async def test_when_the_reask_budget_is_spent_the_yes_goes_through():
    """Never lose a real answer to the guard: no re-ask left -> as before."""
    tc, frames, asked = _gate(handled=False)
    await _final(tc, "हाँ।")
    assert asked == ["हाँ।"]
    assert _forwarded(frames, "हाँ।")


async def test_not_after_a_question():
    tc, frames, asked = _gate(last="ठीक है, मैं आपको details भेज देती हूँ।")
    await _final(tc, "जी।")
    assert asked == []
    assert _forwarded(frames, "जी।")


async def test_words_beyond_a_bare_yes_go_through():
    tc, frames, asked = _gate()
    await _final(tc, "हाँ BCA")
    assert asked == []
    assert _forwarded(frames, "हाँ BCA")


async def test_guard_off_without_caller_audio():
    tc, frames, asked = _gate()
    tc._voice_evidence = None
    await _final(tc, "जी।")
    assert asked == []
    assert _forwarded(frames, "जी।")


# ── over a reply: only a bare yes is THE answer ────────────────────────────

def _cues(frames):
    return [m["content"] for f in frames if isinstance(f, LLMMessagesAppendFrame)
            for m in f.messages if m["content"].startswith("[While you were asking")]


async def _ack_over_question(tc, text):
    now = time.time()
    tc._acked_mid_reply = (text, now - 0.5)
    await tc._answer_ack_after_reply(text, now - 0.5, now, now - 3.0)


async def test_a_greeting_over_the_question_is_not_declared_the_answer():
    tc, frames, asked = _gate(evidence="loud")
    await _ack_over_question(tc, "नमस्कार।")
    cues = _cues(frames)
    assert len(cues) == 1
    assert "ANSWER" not in cues[0] and "ask the question again" in cues[0]


async def test_a_bare_yes_over_the_question_is_still_the_answer():
    tc, frames, asked = _gate(evidence="loud")
    await _ack_over_question(tc, "हाँ जी।")
    cues = _cues(frames)
    assert len(cues) == 1 and "that is their ANSWER" in cues[0]


async def test_a_faint_yes_over_the_question_is_asked_again():
    tc, frames, asked = _gate(evidence="faint")
    await _ack_over_question(tc, "हाँ।")
    assert asked == ["हाँ।"]
    assert _cues(frames) == []


# ── a bare yes on a held line: answered early only when THEY are not talking ──

async def _held_bare_yes(voice_recent, noise_cap=1.6):
    """A bare "हाँ जी" held for the rest of the turn while the VAD never goes
    quiet. Returns when the run went out (s after the hold), or None."""
    from pipecat.frames.frames import LLMContextFrame
    from pipecat.processors.aggregators.llm_context import LLMContext
    import app.diagnostics as dg
    ctx = LLMContext(messages=[{"role": "system", "content": "x"},
                               {"role": "assistant", "content": QUESTION},
                               {"role": "user", "content": "हाँ जी।"}])
    seen = []

    async def _push(frame, direction=None):
        if isinstance(frame, LLMContextFrame):
            seen.append(time.time())

    g = b.RunGuard(ctx, enabled=lambda: True, diag=dg.CallDiagnostics(),
                   short_answer_grace_secs=0.05, short_answer_max_words=3,
                   quiet_for=lambda: 0.0,                       # the VAD never goes quiet
                   noise_cap_secs=noise_cap, bare_yes_cap_secs=0.2,
                   caller_voice_recent=voice_recent)
    g.push_frame = _push
    g.create_task = lambda coro: asyncio.get_event_loop().create_task(coro)
    t0 = time.time()
    await g.process_frame(LLMContextFrame(ctx), D)
    await asyncio.sleep(noise_cap + 2.2)
    return (seen[0] - t0) if seen else None


async def test_a_bare_yes_over_line_noise_is_answered_early():
    """22f161f6: the "voice" after "हाँ" was the line — no voice of theirs."""
    took = await _held_bare_yes(lambda: False)
    assert took is not None and took < 1.3, took        # 0.2 s wait + 0.5 s settle


async def test_a_caller_going_on_after_yes_keeps_the_full_wait():
    """23a3ffd9 / 8b8533fc: "हाँ जी, …" and a 4 s answer whose final has not
    come yet (Sarvam sends it when the speech ends). Their voice is on the
    line, so the bot must not answer the "हाँ जी" over them."""
    took = await _held_bare_yes(lambda: True)
    assert took is not None and took >= 1.6, took       # only the noise cap releases it


async def test_no_caller_audio_no_early_answer():
    took = await _held_bare_yes(None)
    assert took is not None and took >= 1.6, took


async def test_a_failing_voice_check_keeps_the_full_wait():
    def _boom():
        raise RuntimeError("x")
    took = await _held_bare_yes(_boom)
    assert took is not None and took >= 1.6, took


# ── the bot's own echo read as "हाँ": asked again, never the answer ─────────

def _echo_gate(handled):
    tc, frames, asked = _gate(evidence="loud", handled=handled)
    tc._echo_guard = lambda onset: True
    stamped = []
    tc._on_transcript = lambda backchannel=False, substantive=False: stamped.append(backchannel)
    return tc, frames, asked, stamped


async def test_an_echo_yes_is_asked_again_while_the_budget_lasts():
    """A soft real "हाँ" at the question's end has the echo's shape: a re-ask
    (which stands down if they are already answering) instead of a silent drop."""
    tc, frames, asked, stamped = _echo_gate(handled=True)
    await tc.process_frame(VADUserStartedSpeakingFrame(), UP)
    await _final(tc, "हाँ।")
    assert asked == ["हाँ।"]
    assert not _forwarded(frames, "हाँ।")
    assert stamped == [], "stamping a transcript would cancel the re-ask it just asked for"


async def test_an_echo_yes_is_swallowed_when_the_budget_is_spent():
    tc, frames, asked, stamped = _echo_gate(handled=False)
    await tc.process_frame(VADUserStartedSpeakingFrame(), UP)
    await _final(tc, "हाँ।")
    assert asked == ["हाँ।"]
    assert not _forwarded(frames, "हाँ।"), "echo must never reach the model as yes"
    assert stamped == [True]


async def test_a_rescued_yes_is_not_asked_again():
    """app/stt_rescue.py re-transcribes a turn the VAD heard; its "हाँ" can come
    back seconds after the voice, but the voice was there."""
    from app.stt_rescue import rescue_frame
    tc, frames, asked = _gate()
    await tc.process_frame(rescue_frame("हाँ।"), D)
    assert asked == []
    assert _forwarded(frames, "हाँ।")


# ── caller_talking: what RunGuard asks before answering a bare yes early ────

def _after_haan():
    leg = Leg()
    _caller_spoke(leg)
    leg.feed(_voice(0.35, 3000) + _noise(0.35))      # "हाँ जी"
    leg.quiet(0.25)
    return leg


def _talking_through(leg, x, step_secs=0.25):
    step, out = int(step_secs * SR), []
    for i in range(0, len(x) - step + 1, step):
        out.append(leg.a.caller_talking(leg.feed(x[i:i + step])))
    return out


def test_a_long_answer_reads_as_talking_all_the_way_through():
    """The noise floor climbs to the speech level after a few seconds of
    talking; voice_evidence then read 11 of 24 windows as silent. 94925e8f00:
    5 of 6 early releases were a caller still TALKING — never again."""
    out = _talking_through(_after_haan(), _voice(6.0, 2500) + _noise(6.0))
    assert all(out), out.count(False)


def test_noise_a_background_voice_and_silence_are_not_talking():
    for sig in (_noise(3.0, 3000, seed=3), _voice(3.0, 380) + _noise(3.0), _noise(3.0)):
        out = _talking_through(_after_haan(), sig)
        assert not any(out[4:]), out                  # once the "हाँ" is out of the window


def test_unknown_caller_level_counts_as_talking():
    leg = Leg()
    leg.quiet(1.0)
    assert leg.a.caller_talking(leg.t) is True


def test_a_short_real_yes_whose_vad_onset_came_late_is_not_echo():
    """Timing sim ack_over_statement_after_question: the VAD stamps its onset
    ~0.29 s after the voice began; a 0.26 s "हाँ" is over by then. Measured
    from the onset, only its tail was seen and a real answer was echo."""
    leg = Leg()
    _caller_spoke(leg)
    leg.quiet(2.0, bot=True)                          # our reply's last sentence…
    t_voice = leg.t
    leg.feed(_voice(0.26, 2800) + _noise(0.26), bot=True)   # …and their "हाँ" over it
    leg.quiet(0.6, bot=True)
    assert leg.a.echo_suspect(t_voice + 0.29) is False


def test_echo_is_still_echo_when_the_onset_came_late():
    leg = Leg()
    _caller_spoke(leg)
    leg.quiet(2.0, bot=True)
    t_voice = leg.t
    leg.feed(_voice(0.6, 300, f0=205.0) + _noise(0.6), bot=True)  # our own words, ~20 dB down
    leg.quiet(0.4)
    assert leg.a.echo_suspect(t_voice + 0.29) is True


# ── the opening is skipped only when the callee took over ──────────────────

def test_acknowledgements_at_pickup_do_not_skip_the_opening():
    """1b8bd924: "हाँ ठीक है तो।" (4 words) at pickup skipped the opening and
    the model took it as yes to a question never asked."""
    from app.turntake import suppresses_opening
    for t in ("हाँ ठीक है तो।", "हाँ जी बोलिए जी।", "जी हाँ जी हाँ।", "Hello hello हाँ जी।"):
        assert not suppresses_opening(t), t


def test_a_real_takeover_at_pickup_still_skips_the_opening():
    from app.turntake import suppresses_opening
    for t in ("हाँ जी बोलिए, कौन बोल रहा है?", "कौन बोल रहा है भाई आप?",
              "अभी time नहीं है मेरे पास।", "मुझे नहीं चाहिए call मत करो।"):
        assert suppresses_opening(t), t


# ── a yes the VAD DID hear: only loudness can say it was not the caller ─────

def test_far_under_caller_is_loudness_only():
    leg = Leg()
    _caller_spoke(leg)                                # their voice ~70 dB
    t0 = leg.t
    leg.feed(_voice(0.3, 280) + _noise(0.3))          # ~20 dB under: a voice in the room
    t1 = leg.quiet(0.2)
    assert leg.a.far_under_caller(t0, t1) is True
    leg2 = Leg()
    _caller_spoke(leg2)
    t0 = leg2.t
    leg2.feed(_noise(0.3, amp=2500, seed=9))          # loud but pitchless: a real short "Yes."
    t1 = leg2.quiet(0.2)                              # on the line can look like this
    assert leg2.a.far_under_caller(t0, t1) is False


def test_far_under_caller_needs_a_known_level():
    leg = Leg()
    leg.quiet(1.0)
    t0 = leg.t
    leg.feed(_voice(0.3, 280) + _noise(0.3))
    assert leg.a.far_under_caller(t0, leg.quiet(0.2)) is False


async def test_a_vad_heard_yes_far_under_the_caller_is_asked_again():
    """0db133d7 (2026-12-05): "जी।" and "हाँ।" the VAD heard, 20 dB under
    that caller's voice — a voice in the room, not them."""
    tc, frames, asked = _gate(evidence="loud")
    tc._caller_far_under = lambda t0, t1: True
    await tc.process_frame(VADUserStartedSpeakingFrame(), UP)
    await asyncio.sleep(0.05)
    await tc.process_frame(VADUserStoppedSpeakingFrame(), UP)
    await _final(tc, "जी।")
    assert asked == ["जी।"]
    assert not _forwarded(frames, "जी।")


async def test_a_vad_heard_yes_at_the_callers_level_goes_through():
    tc, frames, asked = _gate(evidence="faint")       # pitch says faint — not trusted here
    tc._caller_far_under = lambda t0, t1: False
    await tc.process_frame(VADUserStartedSpeakingFrame(), UP)
    await asyncio.sleep(0.05)
    await tc.process_frame(VADUserStoppedSpeakingFrame(), UP)
    await _final(tc, "Yes.")
    assert asked == []
    assert _forwarded(frames, "Yes.")
