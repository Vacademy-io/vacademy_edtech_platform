/**
 * Keeps the results of overlapping async runs in order.
 *
 * An effect that runs again as each of its inputs lands starts a new async run
 * every time, and those runs finish in any order. Left alone, the last one to
 * FINISH wins, and that can be the first one started: the one worked out from
 * the least complete inputs. With a gate, a run applies its result only when no
 * later-started run has applied one already, so what is on screen can only move
 * forward.
 *
 * A run that fails applies nothing and blocks nothing: an older run that
 * finishes after it may still apply, which beats showing nothing at all.
 */
export interface LatestRunGate {
  /** Call when a run starts. Returns that run's ticket. */
  start(): number;
  /**
   * Call once, right before a run applies its result. True when it may: no
   * later-started run has applied yet. Claiming marks this run as applied.
   */
  claim(ticket: number): boolean;
}

export function createLatestRunGate(): LatestRunGate {
  let started = 0;
  let applied = 0;
  return {
    start: () => ++started,
    claim: (ticket) => {
      if (ticket <= applied) return false;
      applied = ticket;
      return true;
    },
  };
}
