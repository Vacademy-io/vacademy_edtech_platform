import { create } from "zustand";
import { fetchReadAloudAudio, freeVoiceUrl } from "@/services/read-aloud-api";
import { deviceSpeaks, languageOf, primeDevice, speakOnDevice, stopDevice } from "./device-voice";
import type { ReadSegment } from "./page-reader";
import type { ReadSource } from "./sources";

export type ReadAloudVoice = "FREE" | "NATURAL" | "PREMIUM";
export const RATES = [0.75, 1, 1.25, 1.5, 2] as const;

const RATE_KEY = "read-aloud-rate";
/** One request: enough for about a minute, inside the server's limits. */
const BATCH_CHARS = 1000;
const BATCH_SEGMENTS = 12;
/** Ask for the next batch when this few sentences are left ready. */
const READY_AHEAD = 4;
/** Voices the free server voice has. */
const FREE_SERVER = new Set(["en", "hi", "ar"]);

interface ReadAloudState {
  status: "idle" | "loading" | "playing" | "paused";
  /** What is being read: the slide, or the learner's selection. */
  what: "slide" | "selection" | null;
  index: number;
  total: number;
  page: number | null;
  /** More pages follow, so `total` is not the end. */
  openEnded: boolean;
  rate: number;
  problem: "empty" | "failed" | null;
}

const savedRate = () => {
  try {
    const rate = Number(localStorage.getItem(RATE_KEY));
    return (RATES as readonly number[]).includes(rate) ? rate : 1;
  } catch {
    return 1;
  }
};

const IDLE = { status: "idle", what: null, index: 0, total: 0, page: null, openEnded: false } as const;

export const useReadAloud = create<ReadAloudState>(() => ({ ...IDLE, rate: savedRate(), problem: null }));
const set = useReadAloud.setState;
const get = useReadAloud.getState;

interface Session {
  source: ReadSource;
  segments: ReadSegment[];
  voice: ReadAloudVoice;
  slideId?: string;
  uiLanguage: string;
  /** Per segment: its audio, null for "use the device", undefined for "not asked yet". */
  audio: (string | null | undefined)[];
  fetching: Promise<void> | null;
  player: HTMLAudioElement;
}

let session: Session | null = null;
/** Bumped by every start, stop, pause and jump: anything older is ignored. */
let run = 0;

function silence() {
  run += 1;
  stopDevice();
  if (!session) return;
  const { player } = session;
  player.onended = null;
  player.onerror = null;
  player.pause();
}

export function stopReading() {
  silence();
  session?.source.clear?.();
  session = null;
  set({ ...IDLE, problem: null });
}

/** Call from the tap itself, so phones allow the sound that follows. */
export async function startReading(options: {
  what: "slide" | "selection";
  load: () => Promise<ReadSource | null> | ReadSource;
  voice: ReadAloudVoice;
  slideId?: string;
  uiLanguage: string;
}) {
  stopReading();
  primeDevice();
  const player = new Audio();
  player.preload = "auto";
  const mine = ++run;
  set({ ...IDLE, status: "loading", what: options.what, problem: null });
  let source: ReadSource | null = null;
  try {
    source = await options.load();
  } catch (error) {
    console.error("[read-aloud] could not read the page:", error);
  }
  if (run !== mine) return;
  if (!source?.segments.length) {
    set({ ...IDLE, problem: "empty" });
    return;
  }
  session = {
    source,
    segments: source.segments,
    voice: options.voice,
    slideId: options.slideId,
    uiLanguage: options.uiLanguage,
    audio: [],
    fetching: null,
    player,
  };
  set({ total: session.segments.length, openEnded: !!source.more });
  void play(0);
}

/** Audio for the batch that starts at the first sentence not asked for yet, from `from`. */
function prepare(s: Session, from: number): Promise<void> {
  if (s.fetching) return s.fetching.then(() => (s.audio[from] === undefined ? prepare(s, from) : undefined));
  let start = from;
  while (start < s.segments.length && s.audio[start] !== undefined) start += 1;
  let end = start;
  let chars = 0;
  while (end < s.segments.length && end - start < BATCH_SEGMENTS && s.audio[end] === undefined) {
    chars += s.segments[end]!.text.length;
    if (end > start && chars > BATCH_CHARS) break;
    end += 1;
  }
  if (end === start) return Promise.resolve();
  const texts = s.segments.slice(start, end).map((x) => x.text);
  s.fetching = fetchReadAloudAudio(texts, s.slideId)
    .catch((error): (string | null)[] => {
      console.error("[read-aloud] no audio from the server, using the device's voice:", error);
      return texts.map(() => null);
    })
    .then((urls) => {
      urls.forEach((url, i) => (s.audio[start + i] = url));
      s.fetching = null;
    });
  return s.fetching;
}

async function play(index: number) {
  const s = session;
  if (!s) return;
  silence();
  const mine = run;
  const current = () => run === mine && session === s;

  if (index >= s.segments.length && s.source.more) {
    set({ status: "loading" });
    const next = await s.source.more().catch(() => []);
    if (!current()) return;
    s.segments.push(...next);
    set({ total: s.segments.length, openEnded: next.length > 0 });
  }
  const segment = s.segments[index];
  if (!segment) {
    stopReading();
    return;
  }
  set({ index, page: segment.page ?? null, status: "playing" });
  s.source.show?.(index);
  // Listening is studying: the viewers pause a learner's time when nothing moves.
  window.dispatchEvent(new Event("scroll"));

  let url: string | null = null;
  if (s.voice !== "FREE") {
    if (s.audio[index] === undefined) {
      set({ status: "loading" });
      await prepare(s, index);
      if (!current()) return;
      set({ status: "playing" });
    }
    url = s.audio[index] ?? null;
    const ahead = index + READY_AHEAD;
    if (ahead < s.segments.length && s.audio[ahead] === undefined) void prepare(s, index + 1);
    const following = s.audio[index + 1];
    if (following) new Audio(following).preload = "auto";
  }

  const next = () => current() && void play(index + 1);
  const failed = () => {
    if (!current()) return;
    silence();
    s.source.clear?.();
    session = null;
    set({ ...IDLE, problem: "failed" });
  };
  const playUrl = (src: string, onBroken: () => void) => {
    const { player } = s;
    let broken = false;
    const broke = () => {
      if (broken || !current()) return;
      broken = true;
      onBroken();
    };
    player.onended = next;
    player.onerror = broke;
    player.src = src;
    player.defaultPlaybackRate = get().rate;
    player.playbackRate = get().rate;
    player.play().catch((error: unknown) => {
      if (!current()) return;
      // The browser wants another tap before it plays sound.
      if ((error as DOMException)?.name === "NotAllowedError") set({ status: "paused" });
      else broke();
    });
  };
  const language = languageOf(segment.text, s.uiLanguage);
  const freeServer = () => {
    if (FREE_SERVER.has(language.slice(0, 2))) playUrl(freeVoiceUrl(segment.text, language), failed);
    else failed();
  };
  const free = () => {
    if (!deviceSpeaks(language)) freeServer();
    else
      speakOnDevice(segment.text, language, get().rate, (ok) => {
        if (!current()) return;
        if (ok) next();
        else freeServer();
      });
  };
  if (url) playUrl(url, free);
  else free();
}

export function pauseReading() {
  if (!session || get().status === "idle") return;
  silence();
  set({ status: "paused" });
}

/** Resumes at the start of the sentence: phones cannot pause mid-sentence reliably. */
export function resumeReading() {
  if (session && get().status === "paused") void play(get().index);
}

export function skipReading(by: 1 | -1) {
  if (session) void play(Math.max(0, get().index + by));
}

export function changeRate() {
  const at = (RATES as readonly number[]).indexOf(get().rate);
  const rate = RATES[(at + 1) % RATES.length]!;
  set({ rate });
  try {
    localStorage.setItem(RATE_KEY, String(rate));
  } catch {
    // private browsing: the speed lasts until the page closes
  }
  if (!session || get().status !== "playing") return;
  if (session.player.src && !session.player.paused) session.player.playbackRate = rate;
  else void play(get().index);
}
