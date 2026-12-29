import { useSyncExternalStore } from "react";

const hasCoaching = () => document.documentElement.classList.contains("ui-coaching");

function subscribe(listener: () => void): () => void {
  const observer = new MutationObserver(listener);
  observer.observe(document.documentElement, { attributes: true, attributeFilter: ["class"] });
  return () => observer.disconnect();
}

/**
 * Returns true while the "Coaching" skin is on (ui-coaching on <html>).
 *
 * Coaching is drawn on Corporate's pages, so useCorporateTheme() is true as
 * well: ask this first where the two draw different markup. For anything purely
 * visual use a `coach:` class instead.
 */
export function useCoachingTheme(): boolean {
  return useSyncExternalStore(subscribe, hasCoaching, () => false);
}
