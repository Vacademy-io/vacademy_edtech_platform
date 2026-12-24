import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import { BASE_URL } from "@/constants/urls";

/**
 * Simulations: a slide page (an HTML document slide) tells the app what the learner does,
 * step by step, and the app saves it so the teacher can see it.
 *
 * The page posts, as often as it likes:
 *
 *   parent.postMessage({
 *     type: "vacademy:sim",
 *     attempt: "k3j9x2ab",        // made by the page: one run of one part
 *     version: "B00 v3",          // optional
 *     part: "B00",                // optional: the story, case or level
 *     partLabel: "Night at bed 4",
 *     events: [{
 *       n: 12,                    // order within the attempt, from 1
 *       t: 48123,                 // ms since the learner could act
 *       block: "look",            // look | say | decide | point | amount | step | control | system
 *       action: "inspected",      // short, stable: reports group by action + target
 *       target: "monitor",
 *       label: "Looked at the monitor",
 *       value: { ... },           // the fact: words typed, depth chosen, place pointed at
 *       state: { ... },           // the situation at that moment
 *       mark: "unsafe"            // optional judgement: good | unsafe | late | missed | info
 *     }],
 *     end: { outcome: "handover", label: "Handed over at 07:00" }   // optional: the attempt is over
 *   }, "*");
 *
 * Keep a step's `label` the same each time it happens (the class report groups by action +
 * target and shows the wording used most often); what differs goes in `value`.
 *
 * Events are sent in small batches a few seconds apart; the server keeps each numbered
 * event once, so a batch sent twice does no harm. Recording never gets in the learner's
 * way: when it cannot save, it gives up quietly.
 */

export const SIM_MSG = "vacademy:sim";

const EVENTS_URL = `${BASE_URL}/admin-core-service/slide-activity/learner/v1/sim/events`;

const ATTEMPT_KEY = /^[A-Za-z0-9_-]{8,64}$/;
const FLUSH_AFTER_MS = 2500;
const FLUSH_AT_EVENTS = 40;
const BATCH_SIZE = 50;
const MAX_BUFFERED_PER_ATTEMPT = 600;
const MAX_ATTEMPTS_HELD = 20;
const MAX_JSON_CHARS = 2000;
const MAX_FAILURES = 5;
const RETRY_MS = [5000, 15000, 45000, 90000];

export interface SimPlace {
  slideId: string;
  packageSessionId?: string;
  chapterId?: string;
}

export interface SimEventOut {
  n: number;
  t?: number;
  block?: string;
  action: string;
  target?: string;
  label?: string;
  value?: unknown;
  state?: unknown;
  mark?: string;
}

export interface SimBatch extends SimPlace {
  attempt: string;
  version?: string;
  part?: string;
  partLabel?: string;
  events: SimEventOut[];
  end?: { outcome?: string; label?: string };
}

/** SlideSimService.Saved. */
export interface SimSaved {
  attemptId: string | null;
  received: number;
  stop: boolean;
  reason?: string | null;
}

/** Thrown by a sender when the server refused for good (not enrolled, not a simulation slide). */
export class SimRefused extends Error {}

export type SimSender = (batch: SimBatch) => Promise<SimSaved>;

export const postSimEvents: SimSender = async (batch) => {
  try {
    const { data } = await authenticatedAxiosInstance.post<SimSaved>(EVENTS_URL, batch);
    return data;
  } catch (e) {
    const status = (e as { response?: { status?: number } })?.response?.status;
    // 4xx and the platform's 510: asking again will not change the answer.
    if (status && ((status >= 400 && status < 500) || status === 510)) throw new SimRefused(String(status));
    throw e;
  }
};

interface Held {
  version?: string;
  part?: string;
  partLabel?: string;
  events: SimEventOut[];
  /** Event numbers taken in, so a number is buffered once. */
  seen: Set<number>;
  end?: { outcome?: string; label?: string };
  /** Something new to tell the server even with no events (the end). */
  endPending: boolean;
  stopped: boolean;
}

const str = (v: unknown, max: number): string | undefined => {
  if (typeof v !== "string") return undefined;
  const s = v.trim();
  return s ? s.slice(0, max) : undefined;
};

/** A JSON value small enough to keep; anything else is left out. */
const small = (v: unknown): unknown => {
  if (v === undefined || v === null) return undefined;
  try {
    const s = JSON.stringify(v);
    return s !== undefined && s.length <= MAX_JSON_CHARS ? (JSON.parse(s) as unknown) : undefined;
  } catch {
    return undefined;
  }
};

/** One event as the server takes it, or null when it has no number or no action. */
export function cleanSimEvent(raw: unknown): SimEventOut | null {
  if (!raw || typeof raw !== "object") return null;
  const e = raw as Record<string, unknown>;
  const n = typeof e.n === "number" && Number.isFinite(e.n) ? Math.round(e.n) : NaN;
  const action = str(e.action, 60);
  if (!Number.isInteger(n) || n < 1 || n > 100_000 || !action) return null;
  const t = typeof e.t === "number" && Number.isFinite(e.t) && e.t >= 0 ? Math.round(e.t) : undefined;
  const out: SimEventOut = { n, action };
  if (t !== undefined) out.t = t;
  const block = str(e.block, 16);
  if (block) out.block = block;
  const target = str(e.target, 120);
  if (target) out.target = target;
  const label = str(e.label, 300);
  if (label) out.label = label;
  const mark = str(e.mark, 16);
  if (mark) out.mark = mark;
  const value = small(e.value);
  if (value !== undefined) out.value = value;
  const state = small(e.state);
  if (state !== undefined) out.state = state;
  return out;
}

export interface SimRecorder {
  /** A `vacademy:sim` message from the slide page. Anything else is ignored. */
  push(message: unknown): void;
  /** Send what is waiting now. */
  flush(): void;
  /** Send what is waiting and stop. */
  dispose(): void;
}

/**
 * @param place where the slide sits. Read each time the page reports something and never
 *              after that, so a batch sent while the learner moves on still carries the
 *              slide it came from.
 * @param send  how a batch reaches the server
 */
export function createSimRecorder(place: () => SimPlace, send: SimSender = postSimEvents): SimRecorder {
  const held = new Map<string, Held>();
  let timer: ReturnType<typeof setTimeout> | null = null;
  let sending = false;
  let failures = 0;
  let disposed = false;
  let where: SimPlace | null = null;

  const waiting = (h: Held) => !h.stopped && (h.events.length > 0 || h.endPending);

  const schedule = (ms: number) => {
    if (timer !== null) clearTimeout(timer);
    timer = setTimeout(() => {
      timer = null;
      void run();
    }, ms);
  };

  const run = async (): Promise<void> => {
    if (sending || !where) return;
    const next = [...held.entries()].find(([, h]) => waiting(h));
    if (!next) return;
    const [key, h] = next;
    const events = h.events.slice(0, BATCH_SIZE);
    const last = events.length === h.events.length;
    const sendsEnd = last && h.endPending;
    sending = true;
    try {
      const saved = await send({
        slideId: where.slideId,
        packageSessionId: where.packageSessionId,
        chapterId: where.chapterId,
        attempt: key,
        version: h.version,
        part: h.part,
        partLabel: h.partLabel,
        events,
        ...(sendsEnd && h.end ? { end: h.end } : {}),
      });
      failures = 0;
      h.events.splice(0, events.length);
      if (sendsEnd) h.endPending = false;
      if (saved?.stop) {
        h.stopped = true;
        h.events = [];
        h.endPending = false;
      }
    } catch (e) {
      if (e instanceof SimRefused) {
        h.stopped = true;
        h.events = [];
        h.endPending = false;
      } else {
        failures += 1;
        if (failures >= MAX_FAILURES) {
          // The server cannot be reached: stop trying for this slide, keep the learner playing.
          for (const x of held.values()) {
            x.stopped = true;
            x.events = [];
            x.endPending = false;
          }
        }
      }
    } finally {
      sending = false;
    }
    if ([...held.values()].some(waiting)) {
      schedule(failures > 0 ? (RETRY_MS[failures - 1] ?? 90000) : disposed ? 0 : 200);
    }
  };

  return {
    push(message) {
      if (disposed || !message || typeof message !== "object") return;
      const m = message as Record<string, unknown>;
      if (m.type !== SIM_MSG || typeof m.attempt !== "string" || !ATTEMPT_KEY.test(m.attempt)) return;
      const now = place();
      if (!now.slideId) return;
      where = { slideId: now.slideId, packageSessionId: now.packageSessionId, chapterId: now.chapterId };
      let h = held.get(m.attempt);
      if (!h) {
        if (held.size >= MAX_ATTEMPTS_HELD) return;
        h = { events: [], seen: new Set(), endPending: false, stopped: false };
        held.set(m.attempt, h);
      }
      if (h.stopped) return;
      if (!h.version) h.version = str(m.version, 60);
      if (!h.part) h.part = str(m.part, 80);
      if (!h.partLabel) h.partLabel = str(m.partLabel, 200);
      if (Array.isArray(m.events)) {
        for (const raw of m.events) {
          if (h.events.length >= MAX_BUFFERED_PER_ATTEMPT) break;
          const ev = cleanSimEvent(raw);
          if (!ev || h.seen.has(ev.n)) continue;
          h.seen.add(ev.n);
          h.events.push(ev);
        }
      }
      let urgent = h.events.length >= FLUSH_AT_EVENTS;
      if (m.end && typeof m.end === "object") {
        const end = m.end as Record<string, unknown>;
        h.end = { outcome: str(end.outcome, 80), label: str(end.label, 300) };
        h.endPending = true;
        urgent = true;
      }
      if (!waiting(h)) return;
      if (urgent) schedule(0);
      else if (timer === null && !sending) schedule(FLUSH_AFTER_MS);
    },
    flush() {
      if ([...held.values()].some(waiting)) schedule(0);
    },
    dispose() {
      if (disposed) return;
      disposed = true;
      if ([...held.values()].some(waiting)) schedule(0);
    },
  };
}
