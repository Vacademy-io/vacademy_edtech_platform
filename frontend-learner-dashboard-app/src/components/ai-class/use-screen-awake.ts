import { useEffect } from "react";

/** A learner listens for long stretches without touching the phone: keep its screen on while the class runs. */
export function useScreenAwake(on: boolean): void {
  useEffect(() => {
    if (!on || !("wakeLock" in navigator)) return;
    let gone = false;
    let lock: WakeLockSentinel | null = null;
    const ask = () => {
      if (gone || document.visibilityState !== "visible") return;
      navigator.wakeLock
        .request("screen")
        .then((granted) => {
          if (gone) void granted.release().catch(() => undefined);
          else lock = granted;
        })
        .catch(() => undefined); // low battery, or not allowed: the class goes on
    };
    ask();
    // The browser takes it back whenever the page is hidden.
    document.addEventListener("visibilitychange", ask);
    return () => {
      gone = true;
      document.removeEventListener("visibilitychange", ask);
      void lock?.release().catch(() => undefined);
    };
  }, [on]);
}
