"""12-04: a clear "हाँ" got "माफ़ कीजिए, आवाज़ कट गई" (streaming STT missed it), and
"B. Tech?" was split so a stray "Tech?" played later."""
import asyncio
import time

import pytest

from app import stt_rescue as r
from app.sentence_split import skip_initials


# ── sentence split ───────────────────────────────────────────────────────────
def test_b_tech_is_not_split_after_the_initial():
    from pipecat.utils.string import match_endofsentence as orig
    m = skip_initials(orig)
    q = "आप कौन सा course करना चाहते हैं — BBA, BCA, Polytechnic या B. Tech?"
    assert orig(q + " आप") < len(q)                 # the bug: pipecat splits at "B."
    assert m(q + " आप") == len(q)                   # fixed: one sentence
    assert m("… Polytechnic या B. T") == 0          # still waiting for the real end
    assert m("I did M. A. in Hindi. Then") == len("I did M. A. in Hindi.")
    assert m("This is Aarushi from Vacademy. We") == len("This is Aarushi from Vacademy.")


@pytest.mark.asyncio
async def test_the_installed_aggregator_keeps_b_tech_whole():
    from app.sentence_split import install
    from pipecat.utils.text.simple_text_aggregator import SimpleTextAggregator
    assert install() and install()                   # idempotent
    agg = SimpleTextAggregator()
    out = []
    for ch in "या B. Tech? जी हाँ।  ":
        async for a in agg.aggregate(ch):
            out.append(a.text)
    rest = await agg.flush()
    if rest and rest.text.strip():
        out.append(rest.text.strip())
    assert out[0] == "या B. Tech?"


# ── rescue helpers ───────────────────────────────────────────────────────────
def test_same_words_ignores_punctuation_and_case():
    assert r.same_words("हाँ।", "हाँ")
    assert r.same_words("Yes, sir.", "yes sir")
    assert not r.same_words("हाँ", "नहीं")
    assert not r.same_words("", "")


def test_rescue_language():
    assert r.rescue_language("hi-IN") == "hi-IN"
    assert r.rescue_language("en-IN") == "en-IN"
    assert r.rescue_language("hi") == "unknown"
    assert r.rescue_language(None) == "unknown"


@pytest.mark.asyncio
async def test_ring_keeps_recent_caller_audio_and_slices_by_time():
    from pipecat.frames.frames import InputAudioRawFrame
    ring = r.make_ring(max_secs=5.0)
    pushed = []

    async def _push(frame, direction=None):
        pushed.append(frame)
    ring.push_frame = _push
    t0 = time.time()
    for i in range(3):
        f = InputAudioRawFrame(audio=bytes([i]) * 320, sample_rate=8000, num_channels=1)
        await ring.process_frame(f, None)
    assert len(pushed) == 3                           # forwarded first, always
    pcm, sr = ring.slice(t0 - 1, time.time() + 1)
    assert sr == 8000 and pcm == b"\x00" * 320 + b"\x01" * 320 + b"\x02" * 320
    assert ring.slice(t0 - 10, t0 - 5)[0] == b""


@pytest.mark.asyncio
async def test_dedup_drops_the_late_streaming_copy_of_a_rescued_answer():
    from pipecat.frames.frames import TranscriptionFrame
    d = r.make_dedup()
    pushed = []

    async def _push(frame, direction=None):
        pushed.append(frame)
    d.push_frame = _push
    rescued = r.rescue_frame("हाँ।")
    d.note_rescued("हाँ।")
    await d.process_frame(rescued, None)                       # the rescue itself passes
    await d.process_frame(TranscriptionFrame("हाँ", "", ""), None)   # late streaming copy: dropped
    await d.process_frame(TranscriptionFrame("BCA", "", ""), None)   # a new answer: passes
    assert [f.text for f in pushed] == ["हाँ।", "BCA"]
    assert rescued.finalized is True


@pytest.mark.asyncio
async def test_transcribe_returns_empty_on_failure_and_without_a_key():
    assert await r.transcribe(b"", 8000, api_key="k", model="m", language="hi-IN", timeout=1) == ""
    assert await r.transcribe(b"\x00\x00", 8000, api_key="", model="m", language="hi-IN", timeout=1) == ""

    class _Resp:
        status = 500
        async def text(self):
            return "boom"
        async def __aenter__(self):
            return self
        async def __aexit__(self, *a):
            return False

    class _Sess:
        def post(self, *a, **k):
            return _Resp()
    assert await r.transcribe(b"\x00\x00" * 800, 8000, api_key="k", model="saaras:v4",
                              language="hi-IN", timeout=1, session=_Sess()) == ""


# ── outcome tags are never spoken (Global Pest Control 12-04) ────────────────
def test_strip_outcome_labels():
    from app.providers import strip_outcome_labels as s
    assert s("शनिवार की शाम को team आपको callback करेगी। Callback_Booked") == \
        "शनिवार की शाम को team आपको callback करेगी।"
    assert s("Callback_Booked") == ""
    assert s("Thank you. Outcome: Bio_Data_Committed") == "Thank you."
    assert s("Not_Interested.") == ""
    assert s("Your email is ravi_kumar@gmail.com") == "Your email is ravi_kumar@gmail.com"
    assert s("B. Tech में interest note कर लिया है।") == "B. Tech में interest note कर लिया है।"


@pytest.mark.asyncio
async def test_a_tag_only_sentence_is_never_synthesized_and_tags_are_cut():
    from app.providers import _apply_speech_term_map

    class Svc:
        def __init__(self):
            self.sent = []
            self.pushed = []

        async def run_tts(self, text, *a, **k):
            self.sent.append(text)
            yield "audio"

        async def _push_tts_frames(self, src_frame, *a, **k):
            self.pushed.append(src_frame.text)
            return "ok"

    class F:
        def __init__(self, text):
            self.text = text
    svc = _apply_speech_term_map(Svc())
    assert await svc._push_tts_frames(F("Callback_Booked")) is None        # skipped entirely
    assert await svc._push_tts_frames(F("जी, समझ गई।")) == "ok"
    out = [f async for f in svc.run_tts("कल शाम को call करेंगे। Callback_Booked")]
    assert out == ["audio"] and svc.sent == ["कल शाम को call करेंगे।"]
    assert svc.pushed == ["जी, समझ गई।"]
