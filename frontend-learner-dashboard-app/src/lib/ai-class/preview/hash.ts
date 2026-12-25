/** Development only: what the address of the preview page asks for (`/dev/ai-class#…`). */

export const REPLAY_SEATS = ["amit", "bela", "chetan"] as const;
export type ReplaySeat = (typeof REPLAY_SEATS)[number];

/** Moments outside the class, to look at without waiting for them. */
export const REPLAY_DOORS = ["loading", "waiting", "ready", "refused", "error", "missed", "calledoff", "moved", "notgiven"] as const;
export type ReplayDoor = (typeof REPLAY_DOORS)[number];

export interface ReplaySettings {
  mode: "replay";
  seat: ReplaySeat;
  speed: number;
  /** Second of the recording to start from. */
  from: number;
  /** Start outside the class instead of in it. */
  door: ReplayDoor | null;
  /** false: the recorded learner's own answers are left out, so there is time to try the buttons. */
  answers: boolean;
}

export interface LiveSettings {
  mode: "live";
  api: string;
  user: string;
  schedule: string;
  autojoin: boolean;
}

const oneOf = <T extends string>(all: readonly T[], value: string | null): T | null => all.find((v) => v === value) ?? null;

const positive = (value: string | null, otherwise: number): number => {
  const n = Number(value);
  return value !== null && Number.isFinite(n) && n >= 0 ? n : otherwise;
};

/** null = a live address with something missing. */
export function readPreviewHash(hash: string): ReplaySettings | LiveSettings | null {
  const params = new URLSearchParams(hash.replace(/^#/, ""));
  if (params.get("mode") === "live") {
    const api = params.get("api");
    const user = params.get("user");
    const schedule = params.get("schedule");
    if (!api || !user || !schedule) return null;
    return { mode: "live", api: api.replace(/\/+$/, ""), user, schedule, autojoin: params.get("autojoin") === "1" };
  }
  return {
    mode: "replay",
    seat: oneOf(REPLAY_SEATS, params.get("seat")) ?? "amit",
    speed: positive(params.get("speed"), 1) || 1,
    from: positive(params.get("from"), 0),
    door: oneOf(REPLAY_DOORS, params.get("door")),
    answers: params.get("answers") !== "off",
  };
}
