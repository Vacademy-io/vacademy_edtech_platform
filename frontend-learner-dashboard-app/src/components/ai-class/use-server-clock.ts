import { useEffect, useState } from "react";

/**
 * The class server's clock as a value that moves on by itself, for countdowns.
 * `on = false` stops it, so nothing re-renders while there is nothing to count.
 */
export function useServerClock(serverNow: () => number, everyMs = 250, on = true): number {
  const [now, setNow] = useState(serverNow);
  useEffect(() => {
    if (!on) return;
    setNow(serverNow());
    const timer = window.setInterval(() => setNow(serverNow()), everyMs);
    return () => window.clearInterval(timer);
  }, [serverNow, everyMs, on]);
  return now;
}
