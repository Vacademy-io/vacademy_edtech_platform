import { useSyncExternalStore } from "react";

/** Whether this learner closed the story bar here. It stays closed until they sign out. */
const closedHere = new Set<string>();
const listeners = new Set<() => void>();
const keyOf = (owner: string) => `year-review-2026-bar-closed:${owner}`;

function isClosed(owner: string): boolean {
  if (closedHere.has(owner)) return true;
  try {
    return localStorage.getItem(keyOf(owner)) === "1";
  } catch {
    return false;
  }
}

function subscribe(listener: () => void) {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

/** Families share a phone, so it is kept for each learner of each institute. */
export function useBarClosed(owner: string) {
  const closed = useSyncExternalStore(subscribe, () => isClosed(owner));
  const close = () => {
    closedHere.add(owner);
    try {
      localStorage.setItem(keyOf(owner), "1");
    } catch {
      /* storage is blocked: closed until the next load */
    }
    listeners.forEach((listener) => listener());
  };
  return [closed, close] as const;
}
