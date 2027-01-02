/**
 * The sound and the pictures of a recording, made to follow a clock.
 *
 * Each lane has one thing at a time. The elements are made once and used again and again: a browser lets an element
 * play only after a tap, and the tap that starts the recording unlocks all of them together (`unlock`).
 */
import { LANES, placeAt, type Lane, type MediaPlan, type Piece } from "./plan";

/** Further off the clock than this, it is put right. */
const DRIFT_S = 0.35;
/** The class waits for something that is loading, but not for ever. */
const WAIT_MS = 8_000;
const SILENCE = "data:audio/wav;base64,UklGRiQAAABXQVZFZm10IBAAAAABAAEAQB8AAIA+AAACABAAZGF0YQAAAAA=";

export interface ReplayMedia {
  /** Call it from a tap. */
  unlock(): void;
  /**
   * Bring everything to this moment. `playing` = the clock is running. Returns false while something that should
   * be heard or seen now is still loading: hold the clock.
   */
  follow(at: number, playing: boolean, speed: number): boolean;
  /** The AI teacher is heard at this moment. */
  teacherSpeaking(): boolean;
  camera: HTMLVideoElement | null;
  screen: HTMLVideoElement | null;
  /** There is a picture on this lane at this moment. */
  shows(lane: "camera" | "screen"): boolean;
  stop(): void;
}

interface Track {
  pieces: Piece[];
  now: HTMLMediaElement;
  /** The next line, loading while this one is said (only the teacher's lane: her lines follow one another at once). */
  next: HTMLMediaElement | null;
  piece: Piece | null;
  since: number;
}

function load(el: HTMLMediaElement, url: string): void {
  if (el.getAttribute("src") === url) return;
  el.src = url;
  el.load();
}

export class BrowserReplayMedia implements ReplayMedia {
  private readonly tracks: Record<Lane, Track>;
  readonly camera: HTMLVideoElement;
  readonly screen: HTMLVideoElement;

  constructor(plan: MediaPlan) {
    const sound = () => Object.assign(new Audio(), { preload: "auto" });
    const picture = (fit: string) => {
      const el = document.createElement("video");
      Object.assign(el, { muted: true, playsInline: true, preload: "auto" });
      el.className = `size-full ${fit}`;
      return el;
    };
    this.camera = picture("object-cover");
    this.screen = picture("object-contain");
    const track = (lane: Lane, now: HTMLMediaElement, next: HTMLMediaElement | null = null): Track => ({
      pieces: plan[lane], now, next, piece: null, since: 0,
    });
    this.tracks = {
      teacher: track("teacher", sound(), sound()), speaker: track("speaker", sound()), guest: track("guest", sound()),
      camera: track("camera", this.camera), screen: track("screen", this.screen),
    };
  }

  unlock(): void {
    for (const { now, next } of Object.values(this.tracks)) {
      for (const el of [now, next]) {
        if (!el || el.getAttribute("src") || el instanceof HTMLVideoElement) continue; // a silent video needs no tap
        el.src = SILENCE;
        void el.play().catch(() => undefined);
      }
    }
  }

  follow(at: number, playing: boolean, speed: number): boolean {
    let ready = true;
    for (const lane of LANES) {
      const track = this.tracks[lane];
      this.choose(track, at);
      if (track.piece && !this.arrived(track)) ready = false;
    }
    for (const lane of LANES) this.run(this.tracks[lane], at, playing && ready, speed);
    return ready;
  }

  teacherSpeaking(): boolean {
    const { piece, now } = this.tracks.teacher;
    return piece !== null && !now.paused && !now.ended;
  }

  shows(lane: "camera" | "screen"): boolean {
    const { piece, now } = this.tracks[lane];
    return piece !== null && now.readyState >= 2;
  }

  stop(): void {
    for (const { now, next } of Object.values(this.tracks)) {
      for (const el of [now, next]) {
        if (!el) continue;
        el.pause();
        el.removeAttribute("src");
        el.load();
        el.remove();
      }
    }
  }

  /** What this lane has at this moment. */
  private choose(track: Track, at: number): void {
    const i = placeAt(track.pieces, at);
    const found = track.pieces[i];
    const piece = found && at < found.to ? found : null;
    if (piece !== track.piece) {
      track.now.pause();
      track.piece = piece;
      track.since = performance.now();
      if (piece) {
        if (track.next?.getAttribute("src") === piece.url) [track.now, track.next] = [track.next, track.now];
        load(track.now, piece.url);
        // The same words twice are the same file: from its beginning again.
        track.now.currentTime = Math.max(0, (at - piece.from) / 1_000);
      }
    }
    const coming = track.pieces[i + 1];
    if (track.next && coming && coming.url !== piece?.url) load(track.next, coming.url);
  }

  private arrived({ now, since }: Track): boolean {
    return now.readyState >= 3 || now.ended || now.error !== null || performance.now() - since > WAIT_MS;
  }

  private run({ piece, now }: Track, at: number, playing: boolean, speed: number): void {
    if (!piece || !playing) {
      if (!now.paused) now.pause();
      if (!piece) return;
    }
    if (now.playbackRate !== speed) now.playbackRate = speed;
    const place = (at - piece.from) / 1_000;
    const over = Number.isFinite(now.duration) && place >= now.duration;
    if (over) {
      if (!now.paused) now.pause();
      return;
    }
    if (now.readyState > 0 && Math.abs(now.currentTime - place) > DRIFT_S) now.currentTime = Math.max(0, place);
    if (playing && now.paused) void now.play().catch(() => undefined);
  }
}
