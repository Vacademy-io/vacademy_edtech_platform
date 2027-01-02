/**
 * Listens to what an assistant says to the class, on their own device: their
 * microphone's sound, cut into short clips that can each be read by themselves,
 * goes to `read` (speech to text), and the words come out through `onWords`.
 *
 * Nothing here opens a microphone: it is given the sound that is already being
 * sent to the class, and only for as long as it is being sent.
 */
import { ClassRefusedError, ClassRequestError } from "./api";

export const CLIP_MS = 20_000;
/** Shorter than this there is nothing worth reading. */
const SHORTEST_MS = 2_000;
/** Clips being read at the same time; one more is dropped rather than queued (an old one suggests nothing useful). */
const MOST_AT_ONCE = 2;
/** This many failures in a row: whoever listens is told. It goes on trying. */
const FAILURES = 3;
const TYPES = ["audio/webm;codecs=opus", "audio/webm", "audio/mp4", "audio/ogg;codecs=opus"];

export type ListenProblem =
  /** This device or this class cannot do it: it has stopped. */
  | "unavailable"
  /** It does not get through just now; it goes on trying. */
  | "failing";

export interface ListenerOptions {
  read(recording: Blob): Promise<string>;
  onWords(text: string): void;
  onProblem(problem: ListenProblem | null): void;
}

export const canListen = (): boolean => typeof MediaRecorder !== "undefined" && typeof MediaStream !== "undefined";

/** The class this person let the AI teacher listen to them in: opening the page again must not quietly end it. */
const KEPT = "ai-class-listen";

export function listeningKept(scheduleId: string): boolean {
  try {
    return globalThis.sessionStorage?.getItem(KEPT) === scheduleId;
  } catch {
    return false;
  }
}

export function keepListening(scheduleId: string, on: boolean): void {
  try {
    if (on) globalThis.sessionStorage?.setItem(KEPT, scheduleId);
    else globalThis.sessionStorage?.removeItem(KEPT);
  } catch {
    // Storage is blocked: it holds until the page is opened again.
  }
}

/** The server says it for good: not this class, not this language, used up. */
const forGood = (e: unknown): boolean =>
  e instanceof ClassRefusedError || (e instanceof ClassRequestError && e.status !== null && [404, 415, 422].includes(e.status));

export class Listener {
  private track: MediaStreamTrack | null = null;
  private recorder: MediaRecorder | null = null;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private reading = 0;
  private failures = 0;
  private closed = false;

  constructor(private readonly options: ListenerOptions) {}

  /** The sound to listen to from now on; null = stop (the clip being recorded is still read). */
  hear(track: MediaStreamTrack | null): void {
    if (this.closed || track === this.track) return;
    this.track = track;
    this.cut();
    if (track) this.record(track);
  }

  close(): void {
    this.closed = true;
    this.track = null;
    this.cut();
  }

  private cut(): void {
    if (this.timer !== null) clearTimeout(this.timer);
    this.timer = null;
    const { recorder } = this;
    this.recorder = null;
    if (recorder && recorder.state !== "inactive") recorder.stop();
  }

  private record(track: MediaStreamTrack): void {
    let recorder: MediaRecorder;
    const chunks: Blob[] = [];
    const began = Date.now();
    try {
      const mimeType = TYPES.find((type) => MediaRecorder.isTypeSupported(type));
      recorder = new MediaRecorder(new MediaStream([track]), { ...(mimeType ? { mimeType } : {}), audioBitsPerSecond: 32_000 });
      recorder.ondataavailable = (e) => {
        if (e.data.size > 0) chunks.push(e.data);
      };
      recorder.onstop = () => {
        if (this.closed || !chunks.length || Date.now() - began < SHORTEST_MS) return;
        void this.read(new Blob(chunks, { type: recorder.mimeType || chunks[0]?.type || "audio/webm" }));
      };
      recorder.start();
    } catch {
      this.giveUp();
      return;
    }
    this.recorder = recorder;
    // A clip is a whole file of its own: the next recorder starts as this one ends.
    this.timer = setTimeout(() => {
      this.cut();
      if (this.track === track && track.readyState === "live") this.record(track);
    }, CLIP_MS);
  }

  private giveUp(): void {
    if (this.closed) return;
    this.close();
    this.options.onProblem("unavailable");
  }

  private async read(recording: Blob): Promise<void> {
    if (this.reading >= MOST_AT_ONCE) return;
    this.reading += 1;
    try {
      const words = await this.options.read(recording);
      if (this.closed) return;
      if (this.failures >= FAILURES) this.options.onProblem(null);
      this.failures = 0;
      if (words) this.options.onWords(words);
    } catch (e: unknown) {
      if (this.closed) return;
      if (forGood(e) && !(e instanceof ClassRefusedError && e.detail.reason === "voice_busy")) {
        this.giveUp();
        return;
      }
      this.failures += 1;
      if (this.failures === FAILURES) this.options.onProblem("failing");
    } finally {
      this.reading -= 1;
    }
  }
}
