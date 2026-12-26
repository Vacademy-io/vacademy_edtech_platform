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
 *
 * The simulation player (a SIMULATION slide) needs to know more than an HTML slide does:
 * whether the server took an attempt, refused it, or cannot be reached. It passes a
 * watcher, and for a counted attempt asks the recorder to keep trying.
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
/** A connection that has gone dead without closing must fail, so that the batch is tried again. */
const SEND_TIMEOUT_MS = 20000;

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
    const { data } = await authenticatedAxiosInstance.post<SimSaved>(EVENTS_URL, batch, { timeout: SEND_TIMEOUT_MS });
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
  /** The server holds this attempt. */
  accepted: boolean;
  /** The attempt holds all the steps it may (EVENT_LIMIT): only its end is still sent. */
  full: boolean;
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

/** What the recorder tells its owner. Each is optional and is called at most as described. */
export interface SimWatcher {
  /** The server holds this attempt: something of it was saved. Once per attempt. */
  onAccepted?: (attempt: string) => void;
  /**
   * The server did not take this attempt and never will. `reason` is the server's word
   * (ATTEMPTS_USED, UNKNOWN_PART, ATTEMPT_LIMIT, DAILY_LIMIT) or REFUSED. Once per attempt.
   */
  onRefused?: (attempt: string, reason: string) => void;
  /** The end of this attempt has reached the server. */
  onEndSaved?: (attempt: string) => void;
  /** A batch of this attempt has reached the server. After onAccepted and onEndSaved, when those apply. */
  onSaved?: (attempt: string) => void;
  /**
   * A batch of this attempt could not be sent. `failures` counts the tries in a row;
   * `gaveUp` says the recorder has stopped trying for this attempt.
   */
  onTrouble?: (attempt: string, failures: number, gaveUp: boolean) => void;
  /** A batch went through after trouble. */
  onRecovered?: () => void;
}

export interface SimRecorderOptions {
  watch?: SimWatcher;
  /**
   * While this answers true the recorder does not give up on a server it cannot reach: it
   * keeps what it holds and tries again every 90 seconds. For a counted attempt, whose end
   * must not be lost. Not asked after dispose(): from then on it tries five more times.
   */
  keepTrying?: () => boolean;
}

/** `reason` when the server refused with an error and no word of its own. */
export const SIM_REFUSED = "REFUSED";

export interface SimRecorder {
  /**
   * A `vacademy:sim` message from the slide page. Anything else is ignored.
   * @param atOnce send now instead of waiting for the batch to fill
   * @returns false when the message was not taken in: not a simulation message, or an
   *          attempt the recorder has stopped sending
   */
  push(message: unknown, atOnce?: boolean): boolean;
  /** Send what is waiting now. */
  flush(): void;
  /** Send what is waiting and stop taking in more. */
  dispose(): void;
  /**
   * Stop, and let no attempt begin that the server does not hold yet: what is waiting for
   * such an attempt is dropped. For leaving a door the learner was told is shut, so that
   * attempt cannot start after they have gone. Everything else is still sent, as in
   * dispose(): the steps and the end of an attempt the server holds, and an attempt whose
   * end the page has already reported (it was played to the end before the door).
   */
  abandon(): void;
}

/**
 * @param place where the slide sits. Read each time the page reports something and never
 *              after that, so a batch sent while the learner moves on still carries the
 *              slide it came from.
 * @param send  how a batch reaches the server
 */
export function createSimRecorder(
  place: () => SimPlace,
  send: SimSender = postSimEvents,
  options: SimRecorderOptions = {}
): SimRecorder {
  const held = new Map<string, Held>();
  let timer: ReturnType<typeof setTimeout> | null = null;
  let sending = false;
  let failures = 0;
  let disposed = false;
  let where: SimPlace | null = null;

  const waiting = (h: Held) => !h.stopped && (h.events.length > 0 || h.endPending);

  /** The owner's code must never break the recording. */
  const tell = (call: (w: SimWatcher) => void) => {
    if (!options.watch) return;
    try {
      call(options.watch);
    } catch {
      // ignored on purpose
    }
  };

  const stop = (h: Held) => {
    h.stopped = true;
    h.events = [];
    h.endPending = false;
  };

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
      const hadTrouble = failures > 0;
      failures = 0;
      h.events.splice(0, events.length);
      if (sendsEnd) h.endPending = false;
      if (hadTrouble) tell((w) => w.onRecovered?.());
      // A stop that names no attempt means the server never started one.
      const exists = !saved?.stop || !!saved.attemptId || h.accepted;
      if (!exists) {
        stop(h);
        tell((w) => w.onRefused?.(key, saved?.reason || SIM_REFUSED));
      } else {
        if (!h.accepted) {
          h.accepted = true;
          tell((w) => w.onAccepted?.(key));
        }
        if (saved?.stop) {
          // The attempt is full: no more steps, but its end must still get through.
          h.full = true;
          h.events = [];
        }
        if (sendsEnd) tell((w) => w.onEndSaved?.(key));
        tell((w) => w.onSaved?.(key));
      }
    } catch (e) {
      if (e instanceof SimRefused) {
        const wasAccepted = h.accepted;
        stop(h);
        if (wasAccepted) tell((w) => w.onTrouble?.(key, failures + 1, true));
        else tell((w) => w.onRefused?.(key, SIM_REFUSED));
      } else {
        failures += 1;
        const hold = !disposed && options.keepTrying?.() === true;
        const gaveUp = failures >= MAX_FAILURES && !hold;
        if (gaveUp) {
          // The server cannot be reached: stop trying for this slide, keep the learner playing.
          for (const x of held.values()) stop(x);
        }
        tell((w) => w.onTrouble?.(key, failures, gaveUp));
      }
    } finally {
      sending = false;
    }
    if ([...held.values()].some(waiting)) {
      schedule(failures > 0 ? (RETRY_MS[failures - 1] ?? 90000) : disposed ? 0 : 200);
    }
  };

  const dispose = () => {
    if (disposed) return;
    disposed = true;
    // The tries made while the owner was there do not count against the tries on the way out.
    failures = 0;
    if ([...held.values()].some(waiting)) schedule(0);
  };

  return {
    push(message, atOnce = false) {
      if (disposed || !message || typeof message !== "object") return false;
      const m = message as Record<string, unknown>;
      if (m.type !== SIM_MSG || typeof m.attempt !== "string" || !ATTEMPT_KEY.test(m.attempt)) return false;
      const now = place();
      if (!now.slideId) return false;
      where = { slideId: now.slideId, packageSessionId: now.packageSessionId, chapterId: now.chapterId };
      let h = held.get(m.attempt);
      if (!h) {
        if (held.size >= MAX_ATTEMPTS_HELD) {
          // Make room: forget the oldest attempt with nothing left to send (the server has
          // it; if its page reports again it is simply taken in afresh).
          const idle = [...held.entries()].find(([, x]) => !x.stopped && !waiting(x));
          if (!idle) return false;
          held.delete(idle[0]);
        }
        h = { events: [], seen: new Set(), endPending: false, stopped: false, accepted: false, full: false };
        held.set(m.attempt, h);
      }
      if (h.stopped) return false;
      if (!h.version) h.version = str(m.version, 60);
      if (!h.part) h.part = str(m.part, 80);
      if (!h.partLabel) h.partLabel = str(m.partLabel, 200);
      if (Array.isArray(m.events) && !h.full) {
        for (const raw of m.events) {
          if (h.events.length >= MAX_BUFFERED_PER_ATTEMPT) break;
          const ev = cleanSimEvent(raw);
          if (!ev || h.seen.has(ev.n)) continue;
          h.seen.add(ev.n);
          h.events.push(ev);
        }
      }
      let urgent = atOnce;
      if (m.end && typeof m.end === "object") {
        const end = m.end as Record<string, unknown>;
        h.end = { outcome: str(end.outcome, 80), label: str(end.label, 300) };
        h.endPending = true;
        urgent = true;
      }
      if (!waiting(h)) return true;
      // While the server cannot be reached the next try waits its turn: a long attempt must
      // not send on every step. An end, and the owner asking, still go at once.
      const waitingToRetry = failures > 0 && timer !== null;
      if (urgent || (h.events.length >= FLUSH_AT_EVENTS && !waitingToRetry)) schedule(0);
      else if (timer === null && !sending) schedule(FLUSH_AFTER_MS);
      return true;
    },
    flush() {
      if ([...held.values()].some(waiting)) schedule(0);
    },
    dispose,
    abandon() {
      for (const h of held.values()) if (!h.accepted && !h.endPending) stop(h);
      dispose();
    },
  };
}
