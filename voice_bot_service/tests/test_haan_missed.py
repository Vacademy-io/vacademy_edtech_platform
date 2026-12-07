"""The caller's "हाँ" must not go missing — and the bot's own echo must not be one.

Replays of Kashi Institute calls, 2026-12-04 (AI_CALLING_HAAN_MISSED_RCA_2026_12_04.md):
  cc6ab572  a 0.18 s "हाँ" too short for the VAD — no onset, 7 s of silence
  d4c02b5b  the bot's own "…चाहते हैं?" came back quiet and was transcribed "हाँ"
  22f161f6  "हाँ", "हाँ" — the short-answer hold waited until the caller hung up
  1292121f  the orphan re-ask and a late real final played back to back
  opening   a "हाँ" as Kashi's 3.8 s question began was dropped (3 s window)

Pure modules only (no pipecat): caller_audio, callstate, turntake.
"""
import numpy as np

from app.caller_audio import CallerAudio
from app.callstate import CallState, WatchdogConfig, watchdog_decide, apply_decision, ORPHAN_ASK, NONE
from app.turntake import is_bare_affirmation, ack_answer_window_for

SR = 8000
HOP = 160  # 20 ms


# ── synthetic caller leg ──────────────────────────────────────────────────

def _voice(secs: float, amp: float, f0: float = 140.0) -> np.ndarray:
    t = np.arange(int(secs * SR)) / SR
    x = sum(np.sin(2 * np.pi * f0 * k * t) / k for k in range(1, 6))
    return (amp * x / np.max(np.abs(x))).astype(np.float32)


def _noise(secs: float, amp: float = 20.0, seed: int = 0) -> np.ndarray:
    return (np.random.default_rng(seed).normal(0, amp, int(secs * SR))).astype(np.float32)


class Leg:
    """Feeds 20 ms frames into a CallerAudio with a wall clock that advances."""

    def __init__(self, audio: CallerAudio, t0: float = 1000.0):
        self.a, self.t, self.bursts = audio, t0, []

    def feed(self, x: np.ndarray, bot_speaking: bool = False):
        for i in range(0, len(x) - HOP + 1, HOP):
            self.t += HOP / SR
            pcm = np.clip(x[i:i + HOP], -32768, 32767).astype(np.int16).tobytes()
            b = self.a.add(pcm, SR, self.t, bot_speaking)
            if b is not None:
                self.bursts.append(b)
        return self.t

    def silence(self, secs, bot_speaking=False):
        return self.feed(_noise(secs, seed=int(self.t * 10) % 997), bot_speaking)


def _after_question(leg: Leg):
    """Quiet line, the bot asks its question for 3 s, then stops."""
    leg.silence(1.0)
    leg.silence(3.0, bot_speaking=True)
    return leg.t                                     # bot stopped here


# ── fix 6: a "हाँ" shorter than VAD_START_SECS is still seen ───────────────

def test_short_haan_after_question_is_a_burst():
    """cc6ab572: 0.18 s of voice at ~70 dB, 2.3 s after the question ended."""
    leg = Leg(CallerAudio())
    stop = _after_question(leg)
    leg.silence(2.3)
    leg.feed(_voice(0.18, 3000) + _noise(0.18))
    leg.silence(0.5)
    assert len(leg.bursts) == 1
    start, end, peak = leg.bursts[0]
    assert start > stop + 2.0
    assert 0.12 <= end - start <= 0.26
    assert peak > 60


def test_click_is_not_a_burst():
    leg = Leg(CallerAudio())
    _after_question(leg)
    leg.silence(2.0)
    leg.feed(_voice(0.04, 3000) + _noise(0.04))
    leg.silence(0.5)
    assert leg.bursts == []


def test_unvoiced_noise_is_not_a_burst():
    """A thump / rustle: loud but no pitch."""
    leg = Leg(CallerAudio())
    _after_question(leg)
    leg.silence(2.0)
    leg.feed(_noise(0.2, amp=3000, seed=7))
    leg.silence(0.5)
    assert leg.bursts == []


def test_long_speech_is_not_a_burst():
    """A real sentence is the VAD's job, not this one's."""
    leg = Leg(CallerAudio())
    _after_question(leg)
    leg.silence(2.0)
    leg.feed(_voice(1.5, 3000) + _noise(1.5))
    leg.silence(0.5)
    assert leg.bursts == []


def test_sound_inside_the_echo_tail_is_not_a_burst():
    """0.3 s after the bot stops is its own voice coming back, never the caller."""
    leg = Leg(CallerAudio())
    _after_question(leg)
    leg.feed(_voice(0.18, 3000, f0=200) + _noise(0.18))
    leg.silence(0.5)
    assert leg.bursts == []


# ── fix 7: the bot's own echo is not a "हाँ" ──────────────────────────────

def _caller_spoke_then_question(leg: Leg):
    leg.silence(0.6)
    leg.feed(_voice(0.8, 3000) + _noise(0.8))            # caller's own speech, ~70 dB
    leg.silence(0.8)
    leg.silence(2.8, bot_speaking=True)                  # bot's question


def test_quiet_voice_over_the_bots_last_words_is_echo():
    """d4c02b5b: ~50 dB at the bot's pitch over its last 0.2 s and just after."""
    leg = Leg(CallerAudio())
    _caller_spoke_then_question(leg)
    onset = leg.feed(_voice(0.2, 300, f0=200) + _noise(0.2), bot_speaking=True)
    leg.feed(_voice(0.3, 300, f0=200) + _noise(0.3))
    assert leg.a.echo_suspect(onset - 0.2)


def test_loud_haan_at_the_end_of_the_question_is_not_echo():
    """A real caller answering over the tail is as loud as they always are."""
    leg = Leg(CallerAudio())
    _caller_spoke_then_question(leg)
    onset = leg.feed(_voice(0.2, 3000) + _noise(0.2), bot_speaking=True)
    leg.feed(_voice(0.3, 3000) + _noise(0.3))
    assert not leg.a.echo_suspect(onset - 0.2)


def test_unknown_caller_level_never_drops():
    """No speech heard from this caller yet -> fail open (old behaviour)."""
    leg = Leg(CallerAudio())
    leg.silence(1.0)
    leg.silence(2.8, bot_speaking=True)
    onset = leg.feed(_voice(0.2, 300, f0=200) + _noise(0.2), bot_speaking=True)
    leg.feed(_voice(0.3, 300, f0=200) + _noise(0.3))
    assert not leg.a.echo_suspect(onset - 0.2)


def test_quiet_reply_long_after_the_bot_stopped_is_not_echo():
    leg = Leg(CallerAudio())
    _caller_spoke_then_question(leg)
    leg.silence(2.0)
    onset = leg.feed(_voice(0.4, 300) + _noise(0.4))
    assert not leg.a.echo_suspect(onset - 0.4)


# ── watchdog: the burst becomes one re-ask ─────────────────────────────────

T0 = 1000.0


def _cfg(**over):
    base = dict(connected_at=T0, cap_secs=600.0, idle_timeout_secs=1e9, stall_recovery_enabled=False,
                graceful_stop_deadline_secs=25.0, orphan_connect_grace_secs=0.0,
                orphan_window_secs=(3.5, 10.0), burst_reask_enabled=True)
    base.update(over)
    return WatchdogConfig(**base)


def _state_with_burst():
    s = CallState(t=T0)
    s.bot_stopped_t = T0 + 8.0
    s.bot_asked_question = True
    s.burst_started_t, s.burst_stopped_t = T0 + 10.3, T0 + 10.48
    return s


def _kinds(s, c, start, end):
    out, t = [], start
    while t < end:
        d = watchdog_decide(s, t, c)
        apply_decision(s, d, t)
        if d.kind != NONE:
            out.append(d.kind)
        t += 1.0
    return out


def test_burst_after_question_gets_exactly_one_reask():
    assert _kinds(_state_with_burst(), _cfg(), T0 + 11.0, T0 + 25.0).count(ORPHAN_ASK) == 1


def test_burst_reask_off_by_default():
    assert ORPHAN_ASK not in _kinds(_state_with_burst(), _cfg(burst_reask_enabled=False),
                                    T0 + 11.0, T0 + 25.0)


def test_burst_that_was_transcribed_is_not_reasked():
    s = _state_with_burst()
    s.transcript_t = T0 + 10.9
    assert ORPHAN_ASK not in _kinds(s, _cfg(), T0 + 11.0, T0 + 25.0)


def test_burst_inside_a_vad_turn_is_not_reasked():
    s = _state_with_burst()
    s.user_started_t, s.user_stopped_t, s.voice_tick_t = T0 + 10.25, T0 + 11.0, T0 + 11.0
    s.transcript_t = T0 + 11.2
    assert ORPHAN_ASK not in _kinds(s, _cfg(), T0 + 11.5, T0 + 25.0)


def test_burst_without_a_pending_question_is_not_reasked():
    s = _state_with_burst()
    s.bot_asked_question = False
    assert ORPHAN_ASK not in _kinds(s, _cfg(), T0 + 11.0, T0 + 25.0)


def test_no_burst_reask_while_a_faint_yes_reask_is_pending():
    s = _state_with_burst()
    s.faint_reask_pending = True
    assert ORPHAN_ASK not in _kinds(s, _cfg(), T0 + 11.0, T0 + 25.0)


def test_no_vad_orphan_reask_while_a_faint_yes_reask_is_pending():
    # The VAD turn behind a dropped "हाँ" is the same turn the pending re-ask
    # covers: the watchdog must not ask a second time.
    s = CallState(t=T0)
    s.bot_stopped_t = T0 + 8.0
    s.user_started_t, s.user_stopped_t, s.voice_tick_t = T0 + 9.0, T0 + 9.5, T0 + 9.5
    s.faint_reask_pending = True
    assert ORPHAN_ASK not in _kinds(s, _cfg(), T0 + 10.0, T0 + 20.0)
    s.faint_reask_pending = False
    assert ORPHAN_ASK in _kinds(s, _cfg(), T0 + 13.0, T0 + 19.0)


# ── helpers ────────────────────────────────────────────────────────────────

def test_bare_affirmation():
    for yes in ("हाँ।", "हाँ हाँ", "हां जी", "जी।", "हाँ सर", "Yes.", "haan", "बिल्कुल।"):
        assert is_bare_affirmation(yes), yes
    for other in ("हाँ?", "हाँ नहीं", "हाँ BCA", "Hello.", "अच्छा", "ठीक है", "",
                  "[cue]", "हाँ, लेना चाहते हैं।", "हाँ हाँ हाँ हाँ हाँ"):
        assert not is_bare_affirmation(other), other


def test_answer_window_covers_kashis_question():
    q = "क्या आप Bihar Student Credit Card Scheme से college में admission लेना चाहते हैं?"
    w = ack_answer_window_for(q, 3.0)
    assert w > 3.8           # the question takes ~3.8 s to say
    assert w <= 6.0


def test_answer_window_never_shorter_than_base():
    assert ack_answer_window_for("ठीक है?", 3.0) == 3.0
    assert ack_answer_window_for("", 3.0) == 3.0
    assert ack_answer_window_for("x" * 500, 3.0) == 6.0
