"""The call transcript remembers when each line was said, so the dashboard can
show it as a chat that follows the recording."""
import time

from app.bot import CallOutcome, PlayedTranscriptRecorder, TimedTranscript, _touch
from app.report import transcript_turns


def test_lines_get_start_and_end_seconds_since_connect(monkeypatch):
    clock = [1000.0]
    monkeypatch.setattr(time, "time", lambda: clock[0])
    o = CallOutcome(corr="c", context={}, connected_at=clock[0])
    t = o.transcript
    assert isinstance(t, TimedTranscript) and t.t0 == 1000.0
    clock[0] = 1001.5
    t.append({"role": "assistant", "text": "Hello."})
    clock[0] = 1003.0
    t[-1]["text"] += " How are you?"
    _touch(t, t[-1])
    clock[0] = 1004.2
    t.append({"role": "user", "text": "Fine."})
    turns = transcript_turns(t)
    assert turns == [
        {"role": "assistant", "text": "Hello. How are you?", "t": 1.5, "te": 3.0},
        {"role": "user", "text": "Fine.", "t": 4.2, "te": 4.2},
    ]
    # Entries themselves stay plain {role, text}: nothing that reads them changes.
    assert t[0] == {"role": "assistant", "text": "Hello. How are you?"}


def test_merging_two_lines_keeps_the_first_start_and_the_last_end(monkeypatch):
    clock = [0.0]
    monkeypatch.setattr(time, "time", lambda: clock[0])
    t = TimedTranscript()
    clock[0] = 2.0
    a = {"role": "assistant", "text": "One."}
    t.append(a)
    clock[0] = 6.0
    b = {"role": "assistant", "text": "Two."}
    t.append(b)
    clock[0] = 9.0
    _touch(t, a, end_of=b)
    del t[1]
    assert transcript_turns(t) == [{"role": "assistant", "text": "One.", "t": 2.0, "te": 6.0}]


def test_a_plain_list_transcript_still_reports_turns_without_times():
    assert transcript_turns([{"role": "user", "text": " hi "}, {"role": "assistant", "text": ""}]) == [
        {"role": "user", "text": "hi"}]
    _touch([], {})  # no-op, no error


def test_played_recorder_moves_the_end_of_a_growing_line(monkeypatch):
    import asyncio
    from pipecat.frames.frames import TTSTextFrame
    from pipecat.processors.frame_processor import FrameDirection
    clock = [500.0]
    monkeypatch.setattr(time, "time", lambda: clock[0])
    o = CallOutcome(corr="c", context={}, connected_at=clock[0])
    rec = PlayedTranscriptRecorder(o)

    async def _push(*a, **k):
        return None
    rec.push_frame = _push

    async def run():
        for at, text in ((501.0, "Hello there."), (503.5, "We help institutes.")):
            clock[0] = at
            f = TTSTextFrame(text, aggregated_by="sentence")
            await rec.process_frame(f, FrameDirection.DOWNSTREAM)
    asyncio.run(run())
    assert transcript_turns(o.transcript) == [
        {"role": "assistant", "text": "Hello there. We help institutes.", "t": 1.0, "te": 3.5}]
