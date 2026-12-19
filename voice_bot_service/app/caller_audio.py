"""Caller-line loudness: short "हाँ" bursts the VAD cannot see, and echo checks.

Two failures on Kashi Institute calls (2026-12-04) come from the same blind spot
— nothing looked at the caller's audio level except the VAD:

* **A short "हाँ" is never a turn.** Silero declares speech only after
  VAD_START_SECS (0.2 s) of voice. Call cc6ab572: the caller's "हाँ" peaked at
  82 dB but lasted 0.17-0.19 s, so there was no onset, no transcript and no
  re-ask; the bot sat in 7 s of "dead air" until a longer "हाँ, लेना चाहते हैं".
  `CallerAudio` spots such a burst so the orphan re-ask can ask for it again.

* **The bot's own voice reads as "हाँ".** Call d4c02b5b: the tail of the opening
  ("…चाहते हैं?") came back on the caller's line at 44-52 dB — the caller's own
  speech was 63-72 dB — at the bot's pitch (195 Hz vs the caller's 140 Hz),
  and the STT wrote "हाँ।". `echo_suspect` recognises that shape: a voice that
  began over the bot's last words and is far quieter than this caller speaks.

PURE core (`CallerAudio`: numpy only, the caller passes the clock) by the same
rule as callstate.py / caller_gender.py; `make_processor` is the thin pipecat
wrapper. It only measures: every frame is forwarded first and untouched.
"""
from __future__ import annotations

from collections import deque
from typing import Callable, Optional, Tuple

import numpy as np

from .caller_gender import yin_f0

FRAME_SECS = 0.02


def _db(rms: float) -> float:
    return 20.0 * float(np.log10(rms + 1.0))


class CallerAudio:
    """Per-call loudness bookkeeping of the CALLER leg (int16 mono PCM)."""

    def __init__(self, echo_tail_secs: float = 0.6, above_floor_db: float = 18.0,
                 min_abs_db: float = 35.0, min_burst_secs: float = 0.10,
                 max_burst_secs: float = 0.8, min_voiced_windows: int = 2,
                 echo_margin_db: float = 15.0, echo_onset_slack_secs: float = 0.3,
                 onset_lead_secs: float = 0.35):
        self.echo_tail_secs = echo_tail_secs
        self.above_floor_db = above_floor_db
        self.min_abs_db = min_abs_db
        self.min_burst_secs = min_burst_secs
        self.max_burst_secs = max_burst_secs
        self.min_voiced_windows = min_voiced_windows
        self.echo_margin_db = echo_margin_db
        self.echo_onset_slack_secs = echo_onset_slack_secs
        # A VAD onset is stamped ~0.2-0.3 s AFTER the voice began
        # (VAD_START_SECS + processing): measured from the onset, a short
        # "हाँ" is mostly over and only its quiet tail is seen.
        self.onset_lead_secs = onset_lead_secs
        self._buf = np.zeros(0, dtype=np.float32)
        self._sr: Optional[int] = None
        self.bot_speaking = False
        self.bot_stopped_t = 0.0
        # 3 s of clean (bot-silent) frame levels for the noise floor.
        self._floor_hist: deque = deque(maxlen=150)
        # Levels of the caller's clean loud frames over the last minute, for
        # "how loud this caller is" (see speech_level).
        self._speech: deque = deque(maxlen=3000)
        # (t, dB, bot_speaking, voiced) for the last 15 s, for echo checks and
        # voice_evidence. `voiced` is only measured on frames well above the
        # floor (a pitch check per quiet frame would be wasted work).
        self._ring: deque = deque(maxlen=750)
        self._prev_x: Optional[np.ndarray] = None
        # [t, dB, 40 ms of samples ending at t, sr, voiced] for the last 2 s,
        # for caller_talking: voicing measured when asked (once per window —
        # voiced is None until then), not gated on the floor.
        self._recent: deque = deque(maxlen=100)
        self._cur: Optional[dict] = None
        self.last_burst: Optional[Tuple[float, float, float]] = None

    # ── feeding ───────────────────────────────────────────────────────────
    def add(self, pcm: bytes, sr: int, now: float, bot_speaking: bool) -> Optional[Tuple[float, float, float]]:
        """Feed one audio frame that arrived at `now`. Returns a burst
        (start, end, peak_db) the moment one completes, else None."""
        if bot_speaking and not self.bot_speaking:
            self._cur = None                     # a burst cannot run into our own voice
        if not bot_speaking and self.bot_speaking:
            self.bot_stopped_t = now
        self.bot_speaking = bot_speaking
        if not pcm:
            return None
        if self._sr is not None and sr != self._sr:
            self._buf = np.zeros(0, dtype=np.float32)
        self._sr = sr
        self._buf = np.concatenate([self._buf, np.frombuffer(pcm, dtype=np.int16).astype(np.float32)])
        hop = max(1, int(sr * FRAME_SECS))
        done = None
        n_frames = len(self._buf) // hop
        for k in range(n_frames):
            chunk = self._buf[k * hop:(k + 1) * hop]
            # End time of this chunk: the frame arrived at `now`, ending with the last chunk.
            t = now - (n_frames - 1 - k) * FRAME_SECS
            got = self._chunk(chunk, sr, t, bot_speaking)
            if got is not None:
                done = got
        self._buf = self._buf[n_frames * hop:]
        return done

    def _chunk(self, x: np.ndarray, sr: int, t: float, bot_speaking: bool):
        db = _db(float(np.sqrt(np.mean(x * x))) if len(x) else 0.0)
        prev, self._prev_x = self._prev_x, x
        floor0 = self.noise_floor()
        voiced = False
        if prev is not None and db >= self.min_abs_db and (floor0 is None or db >= floor0 + 12.0):
            w = np.concatenate([prev, x])            # 40 ms: two pitch periods at 50 Hz
            voiced = yin_f0(w - float(np.mean(w)), sr) is not None
        self._ring.append((t, db, bot_speaking, voiced))
        if prev is not None:
            self._recent.append([t, db, np.concatenate([prev, x]), sr, None])
        clean = (not bot_speaking) and (t - self.bot_stopped_t >= self.echo_tail_secs)
        if not clean:
            self._cur = None
            return None
        self._floor_hist.append(db)
        floor = self.noise_floor()
        if floor is None:
            return None
        loud = db >= floor + self.above_floor_db and db >= self.min_abs_db
        if loud:
            self._speech.append((t, db))
            if self._cur is None:
                self._cur = {"start": t - FRAME_SECS, "end": t, "peak": db, "quiet": 0, "x": [x]}
            else:
                c = self._cur
                c["end"], c["peak"], c["quiet"] = t, max(c["peak"], db), 0
                c["x"].append(x)
            return None
        if self._cur is None:
            return None
        c = self._cur
        c["quiet"] += 1
        if c["quiet"] < 3:                        # 60 ms of quiet ends a burst
            return None
        self._cur = None
        dur = c["end"] - c["start"]
        if not (self.min_burst_secs <= dur <= self.max_burst_secs):
            return None
        if self._voiced_windows(np.concatenate(c["x"]), sr) < self.min_voiced_windows:
            return None                           # a click or a thump, not a voice
        level = self.speech_level()
        if level is not None and c["peak"] < level - self.echo_margin_db:
            # Far quieter than this caller speaks: a voice in the room, a TV, or
            # our own echo — not them answering (d4c02b5b: a 45 dB tone before
            # the opening, against 71 dB speech).
            return None
        self.last_burst = (c["start"], c["end"], c["peak"])
        return self.last_burst

    @staticmethod
    def _voiced_windows(x: np.ndarray, sr: int) -> int:
        win, hop = int(sr * 0.04), int(sr * 0.02)
        n = 0
        for i in range(0, max(0, len(x) - win) + 1, hop):
            w = x[i:i + win]
            if len(w) == win and yin_f0(w - float(np.mean(w)), sr) is not None:
                n += 1
        return n

    # ── reading ───────────────────────────────────────────────────────────
    def noise_floor(self) -> Optional[float]:
        if len(self._floor_hist) < 10:
            return None
        return float(np.percentile(np.asarray(self._floor_hist), 20))

    def speech_level(self, before: Optional[float] = None) -> Optional[float]:
        """How loud this caller's own speech is: the median of their 10 loudest
        clean frames (their loudest 0.2 s), once 0.2 s of loud audio has been
        heard. NOT a percentile of every loud frame: on a line whose floor is
        digital silence, background and echo also clear the "loud" bar and
        outnumber the words — on d4c02b5b they dragged a p90 down to 48 dB
        while the caller's own "Hello" peaked at 72. A burst of background
        cannot move the top ten; one spike cannot either.

        before: only frames heard before this time — so the sound being
        judged cannot vouch for itself."""
        vals = [db for (t, db) in self._speech if before is None or t < before]
        if len(vals) < 10:
            return None
        top = np.sort(np.asarray(vals))[-10:]
        return float(np.median(top))

    def peak_between(self, t0: float, t1: float, voiced_only: bool = False) -> Optional[float]:
        vals = [db for (t, db, _b, v) in self._ring if t0 <= t <= t1 and (v or not voiced_only)]
        return max(vals) if vals else None

    def voice_evidence(self, t0: float, t1: float, margin_db: float = 12.0,
                       first_voice_min_db: float = 62.0) -> str:
        """Did the caller's line carry THEIR voice between t0 and t1?

        "loud":  a voiced sound within `margin_db` of this caller's own speech
                 level — them, talking into the phone.
        "faint": no voiced sound that loud — background talk, a TV, our own
                 echo, a click or line noise (loud but pitchless is faint).

        Kashi calls, 2026-12-04: 40 bare "हाँ"/"जी" finals with no VAD onset
        behind them, checked on the recordings. 26 were not the caller: 17
        faint (13-18 dB under their own speech), 9 unvoiced noise. Every real
        one peaked within 10 dB of the caller's speech.

        The level is taken from BEFORE t0, so the sound being judged cannot set
        the bar it is measured against (call 5d87619d: the faint "जी" was the
        first sound on the line). Before this caller has said anything loud
        there is no level yet; then a voiced peak under `first_voice_min_db`
        is faint. On 80 such finals, the first-sound phantoms peaked at 45-60
        dB and the real first answers at 57-75 dB (all but two at 63+). The bar
        sits above every phantom: a real answer judged faint is asked for
        again, never dropped (the caller of this decides) — cheaper than a yes
        the caller never gave."""
        peak = self.peak_between(t0, t1, voiced_only=True)
        if peak is None:
            return "faint"
        level = self.speech_level(before=t0)
        bar = first_voice_min_db if level is None else level - margin_db
        return "faint" if peak < bar else "loud"

    def far_under_caller(self, t0: float, t1: float, margin_db: float = 15.0) -> bool:
        """Was everything on the caller's line between t0 and t1 at least
        `margin_db` under this caller's own speech level (measured before t0)?
        Loudness only, no pitch test: on 27 VAD-heard bare yes finals
        (2026-12-05) a real short "Yes."/"जी" often showed under 0.1 s of
        measurable pitch on the phone line, so voicing cannot judge these —
        but every real one peaked within 8 dB of its caller, and the two
        background ones ("जी।", "हाँ।" on 0db133d7) 20 dB under. Unknown level
        or no audio in the window: False (fail open)."""
        level = self.speech_level(before=t0)
        peak = self.peak_between(t0, t1)
        if level is None or peak is None:
            return False
        return peak < level - margin_db

    def caller_talking(self, now: float, secs: float = 1.0, margin_db: float = 15.0,
                       min_voiced: int = 2) -> bool:
        """Is the caller talking right now: at least `min_voiced` voiced 40 ms
        windows within `margin_db` of their own speech level in the last
        `secs`? Unknown level counts as talking (the caller of this waits).

        NOT voice_evidence: that reads the ring's `voiced` flag, which is only
        measured on frames 12 dB over the noise floor — and the floor (20th
        percentile of 3 s of clean audio) climbs to the speech level after a
        few seconds of continuous talking, so a caller in the middle of a long
        answer read as silent (11 of 24 windows in a 6 s synthetic answer).
        Here voicing is measured on every frame loud enough, when asked, and
        each window at most once (a pitch check is ~0.5 ms; asked every 0.1 s
        over 50 windows it would hold the event loop up)."""
        level = self.speech_level()
        if level is None:
            return True
        bar = max(self.min_abs_db, level - margin_db)
        n = 0
        for e in reversed(self._recent):
            t, db = e[0], e[1]
            if t < now - secs:
                break
            if db < bar:
                continue
            if e[4] is None:
                w = e[2]
                e[4] = yin_f0(w - float(np.mean(w)), e[3]) is not None
                e[2] = None                         # measured: the samples are not needed again
            if e[4]:
                n += 1
                if n >= min_voiced:
                    return True
        return False

    def echo_suspect(self, onset_t: float, span_secs: float = 0.6) -> bool:
        """Was the voice that began at `onset_t` the bot's own coming back?

        Both must hold, else False (fail open — the behaviour before this):
        * it began while the bot was still speaking, or within
          `echo_onset_slack_secs` of it stopping;
        * its peak is at least `echo_margin_db` under this caller's own speech
          level (unknown level -> False)."""
        if onset_t <= 0:
            return False
        level = self.speech_level()
        if level is None:
            return False
        # The voice really began up to onset_lead_secs before its VAD onset.
        # Timing sim ack_over_statement_after_question (2026-12-05): a real
        # 70 dB "हाँ" over the bot's last sentence, onset stamped 0.29 s after
        # the voice began; measured from the onset only its tail was seen and
        # it was dropped as echo.
        v0 = onset_t - self.onset_lead_secs
        lo, hi = v0, onset_t + 0.3
        over_bot = any(b for (t, _db, b, _v) in self._ring if lo <= t <= hi)
        # Began within the slack after the bot stopped (a start before the
        # stop is over_bot's case): onset after the stop, estimated start no
        # later than stop + slack.
        after_stop = (onset_t >= self.bot_stopped_t
                      and v0 - self.bot_stopped_t <= self.echo_onset_slack_secs)
        if not (over_bot or after_stop):
            return False
        peak = self.peak_between(v0, onset_t + span_secs)
        return peak is not None and peak <= level - self.echo_margin_db


def make_processor(audio: CallerAudio, is_bot_speaking: Callable[[], bool],
                   on_burst: Callable[[float, float, float], None], clock=None):
    """Pass-through FrameProcessor for right after transport.input(). Forwards
    every frame FIRST, so it can never delay or change the audio path; a
    failure turns it off for the rest of the call."""
    import logging
    import time as _time
    from pipecat.frames.frames import InputAudioRawFrame
    from pipecat.processors.frame_processor import FrameProcessor

    now = clock or _time.time
    log = logging.getLogger(__name__)

    class CallerAudioProbe(FrameProcessor):
        def __init__(self):
            super().__init__()
            self._failed = False

        async def process_frame(self, frame, direction):
            await super().process_frame(frame, direction)
            await self.push_frame(frame, direction)
            if self._failed or not isinstance(frame, InputAudioRawFrame):
                return
            try:
                burst = audio.add(frame.audio, frame.sample_rate, now(), bool(is_bot_speaking()))
                if burst is not None:
                    on_burst(*burst)
            except Exception:
                log.exception("caller-audio: probe failed — off for this call")
                self._failed = True

    return CallerAudioProbe()
