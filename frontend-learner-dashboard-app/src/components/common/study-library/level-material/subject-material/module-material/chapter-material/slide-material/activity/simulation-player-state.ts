import { isSimulationFileId, type SimulationMode } from "./simulation-manifest";

/**
 * The rules of the simulation player, kept apart from the screen so they can be tested:
 * what the server's status means, what the page is told, and what happens to the player
 * as attempts start, are refused, or cannot be saved.
 */

// ── the server's status ──────────────────────────────────────────────────────

export interface SimStatusPart {
  id: string;
  label: string;
  /** Counted assessment attempts so far. */
  used: number;
  /** Attempts left; null = no limit. */
  left: number | null;
  finished: boolean;
}

export interface SimStatusAttempt {
  attemptId: string;
  part: string | null;
  partLabel: string | null;
  mode: SimulationMode;
  finished: boolean;
  outcomeLabel: string | null;
  steps: number;
  startedAt: string | null;
  finishedAt: string | null;
  counted: boolean;
}

/** SlideSimService's answer to `sim/status`, read without trusting its shape. */
export interface SimStatus {
  mode: SimulationMode;
  maxAttempts: number;
  /** Staff, or a slide that is not published: nothing counts and no limit applies. */
  preview: boolean;
  canStart: boolean;
  /** The page to open; null when the slide has none (or what came is not a file id). */
  packageFileId: string | null;
  packageVersion: string;
  parts: SimStatusPart[];
  /** Attempts left when the simulation lists no parts; null = no limit. */
  left: number | null;
  finishedParts: number;
  totalParts: number;
  attempts: SimStatusAttempt[];
}

type Raw = Record<string, unknown>;

const asObject = (v: unknown): Raw => (v && typeof v === "object" && !Array.isArray(v) ? (v as Raw) : {});
const asString = (v: unknown): string | null => (typeof v === "string" && v.trim() ? v : null);
const asCount = (v: unknown): number => (typeof v === "number" && Number.isFinite(v) && v > 0 ? Math.round(v) : 0);
/** Attempts left: a number, or null for "no limit". Anything odd reads as no limit. */
const asLeft = (v: unknown): number | null =>
  typeof v === "number" && Number.isFinite(v) ? Math.max(0, Math.round(v)) : null;
const asMode = (v: unknown): SimulationMode => (v === "ASSESSMENT" ? "ASSESSMENT" : "PRACTICE");

export function readSimStatus(raw: unknown): SimStatus | null {
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) return null;
  const r = raw as Raw;
  const parts: SimStatusPart[] = [];
  for (const item of Array.isArray(r.parts) ? r.parts : []) {
    const p = asObject(item);
    const id = asString(p.id);
    if (!id) continue;
    parts.push({
      id,
      label: asString(p.label) ?? id,
      used: asCount(p.used),
      left: asLeft(p.left),
      finished: p.finished === true,
    });
  }
  const attempts: SimStatusAttempt[] = [];
  for (const item of Array.isArray(r.attempts) ? r.attempts : []) {
    const a = asObject(item);
    const attemptId = asString(a.attemptId);
    if (!attemptId) continue;
    attempts.push({
      attemptId,
      part: asString(a.part),
      partLabel: asString(a.partLabel),
      mode: asMode(a.mode),
      finished: a.status === "FINISHED",
      outcomeLabel: asString(a.outcomeLabel),
      steps: asCount(a.steps),
      startedAt: asString(a.startedAt),
      finishedAt: asString(a.finishedAt),
      counted: a.counted !== false,
    });
  }
  const totalParts = Math.max(1, asCount(r.totalParts) || parts.length);
  return {
    mode: asMode(r.mode),
    maxAttempts: asCount(r.maxAttempts),
    preview: r.preview === true,
    canStart: r.canStart !== false,
    packageFileId: isSimulationFileId(r.packageFileId) ? r.packageFileId : null,
    packageVersion: asString(r.packageVersion) ?? "",
    parts,
    left: asLeft(r.left),
    finishedParts: Math.min(totalParts, asCount(r.finishedParts)),
    totalParts,
    attempts,
  };
}

/** An attempt that counts: an assessment, opened by a learner. Held at the door when it starts. */
export function isCounted(status: SimStatus | null | undefined): boolean {
  return !!status && status.mode === "ASSESSMENT" && !status.preview;
}

/** Every listed part finished (or the one unnamed part): the slide is complete. */
export function isComplete(status: SimStatus | null | undefined): boolean {
  return !!status && !status.preview && status.finishedParts >= status.totalParts;
}

// ── what the page is told ────────────────────────────────────────────────────

export interface SimConfigMessage {
  type: "vacademy:sim:config";
  format: 1;
  preview: boolean;
  mode: SimulationMode;
  /** Attempts left for each part; null when the simulation lists none. */
  parts: Record<string, { left: number | null }> | null;
  /** Attempts left for a simulation without listed parts; null = no limit. */
  left: number | null;
}

export function simulationConfig(status: SimStatus): SimConfigMessage {
  return {
    type: "vacademy:sim:config",
    format: 1,
    preview: status.preview,
    mode: status.mode,
    parts: status.parts.length
      ? Object.fromEntries(status.parts.map((p) => [p.id, { left: status.preview ? null : p.left }]))
      : null,
    left: status.preview ? null : status.left,
  };
}

// ── the player ───────────────────────────────────────────────────────────────

/**
 * The door stands between the learner and a counted attempt: the frame is covered from the
 * page's first report of a new attempt until the server has taken it.
 */
export type Door = "open" | "starting" | "unreachable";

/** Why the player closed itself. */
export type CloseReason = "EXIT" | "ATTEMPTS_USED" | "UNKNOWN_PART" | "NOT_STARTED";

/** What the top bar tells the learner about saving. */
export type SavingNotice =
  /** The server cannot be reached; the steps are kept and sent when it can. */
  | "SAVING_FAILS"
  /** The server will not take this attempt (a practice attempt over the daily cap, or access lost). */
  | "NOT_RECORDED";

export interface PlayerState {
  door: Door;
  /** Attempt keys sent to the server and not answered yet (counted attempts only). */
  pending: string[];
  /** Attempt keys the server holds. */
  accepted: string[];
  /** Attempt keys the server would not take. */
  refused: string[];
  /** Attempt keys whose end the page has reported. */
  ended: string[];
  /** Attempt keys whose end has reached the server. */
  endSaved: string[];
  /** The attempt the page is on: the last new attempt key it reported. */
  current: string | null;
  /** A batch could not be sent, and none has gone through since. */
  failing: boolean;
  notice: SavingNotice | null;
  /** An attempt ended and was saved: progress may have moved. */
  progressMoved: boolean;
  closed: CloseReason | null;
}

export const PLAYER_START: PlayerState = {
  door: "open",
  pending: [],
  accepted: [],
  refused: [],
  ended: [],
  endSaved: [],
  current: null,
  failing: false,
  notice: null,
  progressMoved: false,
  closed: null,
};

export type PlayerEvent =
  /** The page reported steps of an attempt (a `vacademy:sim` message) and the recorder took them. */
  | { type: "message"; attempt: string; end: boolean }
  | { type: "accepted"; attempt: string }
  | { type: "refused"; attempt: string; reason: string }
  | { type: "trouble"; attempt: string; failures: number; gaveUp: boolean }
  | { type: "recovered" }
  /** The learner pressed Try again at the door. */
  | { type: "retry" }
  | { type: "endSaved"; attempt: string }
  /** The page asked to close, or the learner chose to leave. */
  | { type: "exit" };

/** What the screen must do after a step. */
export type PlayerEffect =
  /** Send what the recorder holds now. */
  | "SEND"
  /** Ask the server for the numbers again and tell the page. */
  | "REFRESH_STATUS";

const ATTEMPT_KEY = /^[A-Za-z0-9_-]{8,64}$/;

/** The attempt key of a `vacademy:sim` message, or null when the recorder would ignore it. */
export function attemptKeyOf(message: unknown): string | null {
  const m = asObject(message);
  return m.type === "vacademy:sim" && typeof m.attempt === "string" && ATTEMPT_KEY.test(m.attempt) ? m.attempt : null;
}

/** Whether the player has met this attempt key before. */
export function knowsAttempt(state: PlayerState, attempt: string): boolean {
  return state.pending.includes(attempt) || state.accepted.includes(attempt) || state.refused.includes(attempt);
}

const without = (list: string[], key: string) => list.filter((k) => k !== key);
const withKey = (list: string[], key: string) => (list.includes(key) ? list : [...list, key]);

/** Failures in a row before the learner is told that saving is failing. */
const TELL_AFTER_FAILURES = 2;

/**
 * One step of the player.
 * @param counted whether attempts count right now (an assessment opened by a learner)
 */
export function playerStep(
  state: PlayerState,
  event: PlayerEvent,
  counted: boolean
): { state: PlayerState; effects: PlayerEffect[] } {
  if (state.closed) return { state, effects: [] };
  switch (event.type) {
    case "message": {
      let next = state;
      const effects: PlayerEffect[] = [];
      const isNew = !knowsAttempt(state, event.attempt);
      // The page has moved on to this attempt, whatever became of the one before it.
      if (isNew && state.current !== event.attempt) next = { ...next, current: event.attempt };
      if (counted && isNew) {
        // A new counted attempt: nothing more happens until the server has taken it.
        next = { ...next, pending: [...next.pending, event.attempt], door: "starting" };
        effects.push("SEND");
      }
      if (event.end) next = { ...next, ended: withKey(next.ended, event.attempt) };
      return { state: next, effects };
    }
    case "accepted": {
      const pending = without(state.pending, event.attempt);
      const isNew = !state.accepted.includes(event.attempt);
      return {
        state: {
          ...state,
          pending,
          accepted: withKey(state.accepted, event.attempt),
          door: pending.length ? state.door : "open",
        },
        // The attempt now counts: the numbers the page shows have changed.
        effects: isNew && counted ? ["REFRESH_STATUS"] : [],
      };
    }
    case "refused": {
      const wasPending = state.pending.includes(event.attempt);
      const pending = without(state.pending, event.attempt);
      const next: PlayerState = {
        ...state,
        pending,
        refused: withKey(state.refused, event.attempt),
        door: pending.length ? state.door : "open",
      };
      // The limit is the server's to keep, whatever this screen believed the mode was.
      if (event.reason === "ATTEMPTS_USED" || event.reason === "UNKNOWN_PART") {
        return { state: { ...next, closed: event.reason }, effects: [] };
      }
      // Any other refusal of a counted attempt: it did not start, so the learner must not
      // play on believing it did. In practice the learner plays on and is told it is not kept.
      if (wasPending || counted) return { state: { ...next, closed: "NOT_STARTED" }, effects: [] };
      return { state: { ...next, notice: "NOT_RECORDED" }, effects: [] };
    }
    case "trouble": {
      const failing: PlayerState = { ...state, failing: true };
      if (state.pending.includes(event.attempt)) {
        // Still at the door. A recorder that gave up will never pass it.
        if (event.gaveUp) return { state: { ...failing, closed: "NOT_STARTED" }, effects: [] };
        return { state: { ...failing, door: "unreachable" }, effects: [] };
      }
      const tell = event.gaveUp || (counted && event.failures >= TELL_AFTER_FAILURES);
      const next: PlayerState = tell ? { ...failing, notice: "SAVING_FAILS" } : failing;
      // An earlier attempt's batch failed while a new one waits at the door. The recorder sends
      // in order, so the one at the door has not been tried: the learner must be able to ask again.
      if (state.pending.length && !event.gaveUp) return { state: { ...next, door: "unreachable" }, effects: [] };
      return { state: next, effects: [] };
    }
    case "recovered":
      return {
        state: { ...state, failing: false, notice: state.notice === "SAVING_FAILS" ? null : state.notice },
        effects: [],
      };
    case "retry":
      if (state.door !== "unreachable") return { state, effects: [] };
      return { state: { ...state, door: "starting" }, effects: ["SEND"] };
    case "endSaved":
      return {
        state: {
          ...state,
          ended: withKey(state.ended, event.attempt),
          endSaved: withKey(state.endSaved, event.attempt),
          progressMoved: true,
        },
        effects: ["REFRESH_STATUS"],
      };
    case "exit":
      return { state: { ...state, closed: "EXIT" }, effects: [] };
  }
}

/**
 * Whether leaving now gives up a counted attempt, so the learner is asked first. Only the
 * attempt the page is on is judged: one the learner left earlier, through the page's own
 * menu, is not being given up now. Not at a door that could not be passed: that attempt has
 * not started.
 */
export function leavingCostsAnAttempt(state: PlayerState, counted: boolean): boolean {
  if (!counted || state.closed) return false;
  if (state.door === "starting") return true;
  const now = state.current;
  return !!now && state.accepted.includes(now) && !state.ended.includes(now);
}

/**
 * Whether leaving now may lose the end of a counted attempt: the page has reported it, the
 * server cannot be reached, and it has not been saved. The learner is told before they go.
 */
export function leavingMayLoseAResult(state: PlayerState, counted: boolean): boolean {
  if (!counted || state.closed || !state.failing) return false;
  return state.ended.some((key) => !state.refused.includes(key) && !state.endSaved.includes(key));
}

/**
 * Whether the learner is leaving a door they were told is shut. An attempt that was waiting
 * there must then not start after they have gone.
 */
export function leavesAShutDoor(state: PlayerState): boolean {
  return state.door === "unreachable";
}
