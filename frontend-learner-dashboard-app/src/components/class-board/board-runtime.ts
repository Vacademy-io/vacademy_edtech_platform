/**
 * The link between a placed item's player and its control strip. Each player
 * publishes where it is and registers what can be done to it; each strip
 * subscribes to its own item. No React — a tiny per-item store.
 */

export interface EmbedStatus {
  ready: boolean;
  /** The item could not be loaded (the box shows the quiet "not available" card). */
  failed: boolean;
  /** Deck: slide number; PDF: page number (both 1-based). */
  current: number;
  total: number;
  atStart: boolean;
  atEnd: boolean;
  /** Video. */
  playing: boolean;
  time: number;
  duration: number;
  /** Page (html / doc): the frame can still scroll that way. */
  canScrollUp?: boolean;
  canScrollDown?: boolean;
}

export interface EmbedControls {
  /** Deck: one build step; PDF: one page; video: a few seconds. */
  step: (delta: 1 | -1) => void;
  togglePlay?: () => void;
  seek?: (seconds: number) => void;
}

export const IDLE_STATUS: EmbedStatus = {
  ready: false,
  failed: false,
  current: 0,
  total: 0,
  atStart: true,
  atEnd: true,
  playing: false,
  time: 0,
  duration: 0,
};

export interface BoardRuntime {
  publish: (id: string, patch: Partial<EmbedStatus>) => void;
  getStatus: (id: string) => EmbedStatus;
  subscribe: (id: string, listener: () => void) => () => void;
  setControls: (id: string, controls: EmbedControls | null) => void;
  getControls: (id: string) => EmbedControls | null;
}

export function createBoardRuntime(): BoardRuntime {
  const status = new Map<string, EmbedStatus>();
  const controls = new Map<string, EmbedControls>();
  const listeners = new Map<string, Set<() => void>>();
  return {
    publish(id, patch) {
      const before = status.get(id) ?? IDLE_STATUS;
      const keys = Object.keys(patch) as (keyof EmbedStatus)[];
      if (keys.every((key) => before[key] === patch[key])) return;
      status.set(id, { ...before, ...patch });
      listeners.get(id)?.forEach((listener) => listener());
    },
    getStatus: (id) => status.get(id) ?? IDLE_STATUS,
    subscribe(id, listener) {
      let set = listeners.get(id);
      if (!set) {
        set = new Set();
        listeners.set(id, set);
      }
      set.add(listener);
      return () => {
        set?.delete(listener);
      };
    },
    setControls(id, next) {
      if (next) controls.set(id, next);
      else controls.delete(id);
    },
    getControls: (id) => controls.get(id) ?? null,
  };
}

/** m:ss (or h:mm:ss) for a video position. */
export function formatClock(totalSeconds: number): string {
  const s = Number.isFinite(totalSeconds) && totalSeconds > 0 ? Math.floor(totalSeconds) : 0;
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const sec = String(s % 60).padStart(2, "0");
  return h > 0 ? `${h}:${String(m).padStart(2, "0")}:${sec}` : `${m}:${sec}`;
}
