/**
 * What has the big part of the class screen right now. One thing at a time: a
 * learner's own turn first, then an open question, then its result, and the
 * board whenever nothing else needs the room.
 */
import type { ClassState } from "@/lib/ai-class/class-state";
import type { ClassYou, DoubtItem, LeaderRow } from "@/lib/ai-class/protocol";

export type StageMoment =
  /** In the class, but how it stands has not arrived yet. */
  | "settling"
  | "lobby"
  | "board"
  | "question"
  /** The quick guess is over: nothing to mark, just thanks. */
  | "thanks"
  | "reveal"
  | "leaderboard"
  | "my_turn"
  | "doubts";

export function stageMoment(
  state: Pick<ClassState, "snapshotSeen" | "phase" | "floor" | "question" | "reveal" | "leaderboard">,
): StageMoment {
  if (!state.snapshotSeen) return "settling";
  if (state.phase === "lobby") return "lobby";
  if (state.floor.mine) return "my_turn";
  if (state.question) return "question";
  if (state.reveal?.onShow) return state.reveal.body.kind === "guess" ? "thanks" : "reveal";
  if (state.leaderboard.onShow && state.leaderboard.top.length > 0) return "leaderboard";
  if (state.phase === "doubts") return "doubts";
  return "board";
}

/**
 * Staff paused the class, but it takes hold after the step under way: the clock
 * of an open question or of a turn to speak runs on, so neither is covered.
 */
export function pauseWaits(state: Parameters<typeof stageMoment>[0]): boolean {
  const moment = stageMoment(state);
  return moment === "my_turn" || (moment === "question" && state.question?.closed === false);
}

export interface ScoreRow extends LeaderRow {
  me: boolean;
}

/** The top rows with this learner marked, and their own row when they are not among them. */
export function scoreRows(top: LeaderRow[], you: ClassYou | null, myName: string | null): { rows: ScoreRow[]; own: ScoreRow | null } {
  const first = (myName ?? "").trim().split(/\s+/)[0]?.toLowerCase() ?? "";
  // The list carries first names only: the row is mine when rank, points and name all agree.
  const mine = you && you.rank !== null
    ? top.findIndex((r) => r.rank === you.rank && r.points === you.points && (!first || r.name.toLowerCase() === first))
    : -1;
  const rows = top.map((row, i) => ({ ...row, me: i === mine }));
  const own = you && you.rank !== null && mine < 0
    ? { rank: you.rank, name: (myName ?? "").trim().split(/\s+/)[0] ?? "", points: you.points, streak: you.streak, me: true }
    : null;
  return { rows, own };
}

/** The doubts still waiting: the room's list keeps an answered one until question time is over. */
export function waitingDoubts({ items, answered }: Pick<ClassState["doubts"], "items" | "answered">): DoubtItem[] {
  if (answered.length === 0) return items;
  const done = new Set(answered.map((d) => d.id));
  return items.filter((d) => !done.has(d.id));
}
