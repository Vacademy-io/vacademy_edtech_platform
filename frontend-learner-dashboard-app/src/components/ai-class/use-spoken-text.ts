import { useCallback, useEffect, useRef, useState } from "react";

/**
 * Speech as text for the AI class: record a short clip on a tap, turn it into
 * text, hand the text over. The recording goes to the speech-to-text call only;
 * classmates never hear it.
 *
 * Not `useVoiceRecorder`: that one ends a turn by itself when the speaker goes
 * quiet, and names every recording webm, while Safari records mp4 (the server
 * reads the clip by its type).
 */

/** The server refuses anything over 30 seconds: stop a little before, as a recorder ends late. */
export const MAX_SPEECH_SECONDS = 28;
const TYPES = ["audio/webm;codecs=opus", "audio/webm", "audio/mp4", "audio/ogg;codecs=opus"];
const LEVEL_STEPS = 5;

export type SpokenStatus = "idle" | "starting" | "recording" | "reading";
export type SpokenProblem =
  /** The microphone was refused. */
  | "blocked"
  /** There is none, or it could not be opened. */
  | "no_mic"
  /** It was recorded, but no text came back. */
  | "failed";

interface Clip {
  stream: MediaStream;
  recorder: MediaRecorder;
  chunks: Blob[];
  audio: AudioContext | null;
  timer: number;
}

export function speechSupported(): boolean {
  return typeof MediaRecorder !== "undefined" && typeof navigator !== "undefined" && Boolean(navigator.mediaDevices?.getUserMedia);
}

/** How loud it is, 0 to 5, so a learner sees that they are heard. */
function levelMeter(audio: AudioContext, stream: MediaStream): () => number {
  const analyser = audio.createAnalyser();
  analyser.fftSize = 256;
  audio.createMediaStreamSource(stream).connect(analyser);
  const wave = new Uint8Array(analyser.fftSize);
  return () => {
    analyser.getByteTimeDomainData(wave);
    let peak = 0;
    for (const sample of wave) peak = Math.max(peak, Math.abs(sample - 128) / 128);
    return Math.min(LEVEL_STEPS, Math.round(peak * 2 * LEVEL_STEPS));
  };
}

function release(clip: Clip): void {
  window.clearInterval(clip.timer);
  clip.stream.getTracks().forEach((track) => track.stop());
  void clip.audio?.close().catch(() => undefined);
}

interface Options {
  transcribe(recording: Blob): Promise<string>;
  onText(text: string): void;
  /** Recording stops by itself after this long. */
  maxSeconds?: number;
}

export function useSpokenText({ transcribe, onText, maxSeconds = MAX_SPEECH_SECONDS }: Options) {
  const [status, setStatus] = useState<SpokenStatus>("idle");
  const [problem, setProblem] = useState<SpokenProblem | null>(null);
  /** The server's own words about what went wrong, when it sent any. */
  const [sentence, setSentence] = useState<string | null>(null);
  const [seconds, setSeconds] = useState(0);
  const [level, setLevel] = useState(0);
  const clipRef = useRef<Clip | null>(null);
  /** Goes up with every start and cancel: an older clip that finishes late is ignored. */
  const turnRef = useRef(0);
  const latest = useRef({ transcribe, onText });
  latest.current = { transcribe, onText };

  const stop = useCallback(() => {
    const clip = clipRef.current;
    if (clip && clip.recorder.state !== "inactive") clip.recorder.stop();
  }, []);

  const cancel = useCallback(() => {
    turnRef.current += 1;
    const clip = clipRef.current;
    clipRef.current = null;
    if (clip) {
      if (clip.recorder.state !== "inactive") clip.recorder.stop();
      release(clip);
    }
    setStatus("idle");
  }, []);

  const start = useCallback(async () => {
    if (clipRef.current) return;
    turnRef.current += 1;
    const turn = turnRef.current;
    setProblem(null);
    setSentence(null);
    setSeconds(0);
    setLevel(0);
    setStatus("starting");
    let stream: MediaStream;
    try {
      stream = await navigator.mediaDevices.getUserMedia({ audio: { channelCount: 1, echoCancellation: true, noiseSuppression: true } });
    } catch (e: unknown) {
      if (turn !== turnRef.current) return;
      const name = e instanceof DOMException ? e.name : "";
      setProblem(name === "NotAllowedError" || name === "SecurityError" ? "blocked" : "no_mic");
      setStatus("idle");
      return;
    }
    if (turn !== turnRef.current) {
      stream.getTracks().forEach((track) => track.stop());
      return;
    }
    let recorder: MediaRecorder;
    try {
      const mimeType = TYPES.find((type) => MediaRecorder.isTypeSupported(type));
      recorder = new MediaRecorder(stream, { ...(mimeType ? { mimeType } : {}), audioBitsPerSecond: 48_000 });
    } catch {
      stream.getTracks().forEach((track) => track.stop());
      setProblem("no_mic");
      setStatus("idle");
      return;
    }
    let audio: AudioContext | null = null;
    let meter: (() => number) | null = null;
    try {
      audio = new AudioContext();
      meter = levelMeter(audio, stream);
    } catch {
      meter = null; // only the little bars are lost
    }
    const began = Date.now();
    const clip: Clip = {
      stream, recorder, chunks: [], audio,
      timer: window.setInterval(() => {
        const spent = (Date.now() - began) / 1000;
        setSeconds(Math.floor(spent));
        if (meter) setLevel(meter());
        if (spent >= maxSeconds && recorder.state !== "inactive") recorder.stop();
      }, 150),
    };
    clipRef.current = clip;
    recorder.ondataavailable = (e) => {
      if (e.data.size > 0) clip.chunks.push(e.data);
    };
    recorder.onstop = () => {
      release(clip);
      if (turn !== turnRef.current) return;
      clipRef.current = null;
      const recording = new Blob(clip.chunks, { type: recorder.mimeType || clip.chunks[0]?.type || "audio/webm" });
      setStatus("reading");
      latest.current
        .transcribe(recording)
        .then((text) => {
          if (turn !== turnRef.current) return;
          setStatus("idle");
          if (text) latest.current.onText(text);
          else setProblem("failed");
        })
        .catch((e: unknown) => {
          if (turn !== turnRef.current) return;
          const said = (e as { sentence?: unknown } | null)?.sentence;
          setSentence(typeof said === "string" ? said : null);
          setProblem("failed");
          setStatus("idle");
        });
    };
    recorder.start();
    setStatus("recording");
  }, [maxSeconds]);

  // The screen goes away: the microphone goes with it.
  useEffect(
    () => () => {
      turnRef.current += 1;
      const clip = clipRef.current;
      clipRef.current = null;
      if (!clip) return;
      if (clip.recorder.state !== "inactive") clip.recorder.stop();
      release(clip);
    },
    [],
  );

  return { status, problem, sentence, seconds, level, start, stop, cancel };
}

export type SpokenText = ReturnType<typeof useSpokenText>;
