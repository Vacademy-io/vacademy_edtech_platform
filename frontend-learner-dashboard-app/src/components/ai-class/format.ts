/** Times and numbers of the AI class screens. No React, so they are tested alone. */

/** Whole seconds to show for a time left: 1 ms is still "1", and 0 only when it is really over. */
export const secondsLeft = (ms: number): number => Math.max(0, Math.ceil(ms / 1000));

/** A countdown: `0:23`, `12:05`, `1:02:09`. */
export function countdown(ms: number): string {
  const total = secondsLeft(ms);
  const hours = Math.floor(total / 3600);
  const minutes = Math.floor((total % 3600) / 60);
  const seconds = String(total % 60).padStart(2, "0");
  return hours > 0 ? `${hours}:${String(minutes).padStart(2, "0")}:${seconds}` : `${minutes}:${seconds}`;
}

/** Time spent, in whole minutes: at least 1 for anything above zero. */
export const wholeMinutes = (ms: number): number => (ms <= 0 ? 0 : Math.max(1, Math.round(ms / 60_000)));

/** `part` of `whole` as a whole percentage, 0 when there is nothing to divide by. */
export const percentOf = (part: number, whole: number): number =>
  whole > 0 ? Math.min(100, Math.max(0, Math.round((part / whole) * 100))) : 0;

/** How much of the time is left, from 1 (just opened) to 0. */
export const fractionLeft = (msLeft: number, totalMs: number): number =>
  totalMs > 0 ? Math.min(1, Math.max(0, msLeft / totalMs)) : 0;

/** How a class that is over ended, as far as a learner is told. */
export type EndingKind =
  /** It was given, to its end or not. */
  | "given"
  /** Nobody came, so it did not run. */
  | "nobody"
  | "cancelled"
  /** Moved to another time: it is given then. */
  | "moved"
  /** It could not be given this time. Which of the reasons is for staff, not for a learner. */
  | "notGiven";

/**
 * `reason` is the class's end reason (`ended.reason`, or the report's), `doorState` what the door says when there
 * is none, `begun` the server's word on whether any of it was taught (null: it did not say, the reason decides).
 */
export function endingKind(reason: string | null, doorState: string | null, begun: boolean | null = null): EndingKind {
  if (reason === "cancelled" || (reason === null && doorState === "cancelled")) return "cancelled";
  if (begun === true) return "given";
  if (reason === "rescheduled") return "moved";
  if (reason === "nobody_came" || reason === "missed" || doorState === "missed") return "nobody";
  if (reason === "no_lesson" || reason === "credits" || reason === "error") return "notGiven";
  // Closed in its lobby (by staff, or the room could not be reached): nothing was taught.
  return begun === false ? "notGiven" : "given";
}

/** Reasons that mean the class stopped before its lesson was done. */
const EARLY: ReadonlySet<string> = new Set(["ended_by_staff", "room_down", "stopped", "cancelled", "error"]);

const PLAIN_TITLE = { cancelled: "end.cancelledTitle", moved: "end.movedTitle", notGiven: "end.notGivenTitle" } as const;

/** What the end screen says about an ending. */
export interface EndingView {
  title: "end.title" | (typeof PLAIN_TITLE)[keyof typeof PLAIN_TITLE];
  /** None of it was taught: one card says so, in place of results. Never why: that is for staff. */
  plain: keyof typeof PLAIN_TITLE | null;
  /** Nobody came, so it did not run. */
  nobody: boolean;
  /** It was taught, and stopped before its lesson was done. */
  early: boolean;
}

/**
 * `begun` is the server's word on whether any of the class was taught. Where it gave none, `hasResults` (this
 * device has a podium, or a report with questions) stands in for it. A class called off in the middle was
 * taught: it keeps its report, under a heading that says it was cancelled.
 */
export function endingView(reason: string | null, doorState: string | null, begun: boolean | null, hasResults: boolean): EndingView {
  const kind = endingKind(reason, doorState, begun);
  const taught = begun ?? hasResults;
  const plain = (kind === "cancelled" || kind === "moved" || kind === "notGiven") && !taught ? kind : null;
  return {
    title: plain ? PLAIN_TITLE[plain] : kind === "cancelled" ? PLAIN_TITLE.cancelled : "end.title",
    plain,
    nobody: kind === "nobody",
    early: plain === null && kind !== "nobody" && reason !== null && EARLY.has(reason),
  };
}

/** The letter of an option: A, B, C… */
export const optionLetter = (index: number): string => String.fromCharCode(65 + (index % 26));
