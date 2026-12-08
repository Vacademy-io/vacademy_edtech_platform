"""2026-12-05: voicemail / call-screen handling from the 72 machine calls of
12-03/04 — a declined call screen is hung up on at once."""
import inspect

import pytest

import app.bot as b
from app.turntake import is_carrier_announcement, is_voicemail_prompt, screen_declined_line
from tests.test_hold import _Rec, _collector, _say, clock  # noqa: F401  (fixture)

_SCREEN = (
    (0.8, "Hi, if you record your name and reason for calling, I'll see if this person is available."),
    (14.0, "Thanks."),
    (15.0, "Please stay on the line."),
)
_DECLINE = (30.0, "I'm sorry, this person is not available. If you would like to leave an "
                  "additional message, please reply after the tone.")


@pytest.mark.asyncio
async def test_a_declined_call_screen_is_hung_up_on(clock):
    rec = _Rec()
    tc = _collector(rec, machine=True)
    for at, line in _SCREEN:
        await _say(tc, clock, at, line)
    tc._in_machine_window = lambda: False          # the verdict comes ~30-40 s in
    await _say(tc, clock, 25.0, "Hello.")          # relayed — counts as a "turn"
    assert not tc.screen_declined()
    await _say(tc, clock, *_DECLINE)
    assert tc.screen_declined()
    assert _DECLINE[1] not in rec.forwarded(), "the recorder's line reached the model"


@pytest.mark.asyncio
async def test_the_decline_interrupts_a_reply_that_is_playing(clock):
    rec = _Rec()
    tc = _collector(rec, machine=True)
    for at, line in _SCREEN:
        await _say(tc, clock, at, line)
    tc._is_bot_speaking = lambda: True
    await _say(tc, clock, *_DECLINE)
    assert rec.interruptions >= 1


@pytest.mark.asyncio
@pytest.mark.parametrize("said", ["Not available right now, call me later.",
                                  "हाँ बोलिए, मैं बात कर रहा हूँ।"])
async def test_a_person_after_the_screen_is_not_a_decline(clock, said):
    rec = _Rec()
    tc = _collector(rec, machine=True)
    for at, line in _SCREEN:
        await _say(tc, clock, at, line)
    tc._in_machine_window = lambda: False
    await _say(tc, clock, 25.0, said)
    assert not tc.screen_declined(), said


@pytest.mark.asyncio
async def test_no_screen_means_no_decline(clock):
    rec = _Rec()
    tc = _collector(rec, machine=False)
    await _say(tc, clock, 20.0, "Please reply after the tone.")
    assert not tc.screen_declined()


def test_truecaller_hindi_voicemail_is_a_recorder():
    for line in ("यह मेरा Truecaller voicemail है।", "कृपया beep के बाद अपना संदेश छोड़ें।"):
        assert is_carrier_announcement(line) and is_voicemail_prompt(line), line
    assert not screen_declined_line("मैं अभी busy हूँ, बाद में call कीजिए")


@pytest.mark.asyncio
async def test_a_carrier_voicemail_keeps_the_idle_hang_up(clock):
    """a11e6709: a person has been heard after the recording — no instant hang-up."""
    rec = _Rec()
    tc = _collector(rec, machine=True)
    await _say(tc, clock, 2.0, "Your call has been forwarded to voicemail.")
    await _say(tc, clock, 6.0, "Please record your message.")
    assert tc.looks_like_voicemail()
    assert not tc.screen_declined()


def test_watchdog_hangs_up_on_a_declined_screen_behind_a_switch():
    src = inspect.getsource(b)
    i = src.index("voicemail: the call screen declined")
    wd = src[i - 400:i]
    assert "settings.voicemail_hangup_enabled" in wd and "transcript.screen_declined()" in wd
