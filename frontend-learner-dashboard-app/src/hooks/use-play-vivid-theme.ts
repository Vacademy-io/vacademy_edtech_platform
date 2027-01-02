import { useState, useEffect } from "react";

/**
 * Returns true when the Play skin proper is on: ui-play AND ui-play-vivid on
 * <html>. Cleaner Play carries ui-play alone, so usePlayTheme() is true for
 * both and this hook is what tells them apart (see lib/app-skin.ts).
 *
 * Looks are told apart in CSS (the `vivid:` variant). Use this only for what
 * CSS cannot decide: a colour handed to a chart, or which celebration to fire.
 */
export function usePlayVividTheme(): boolean {
  const [isVivid, setIsVivid] = useState(isPlayVivid);

  useEffect(() => {
    const root = document.documentElement;
    const observer = new MutationObserver(() => setIsVivid(isPlayVivid()));
    observer.observe(root, { attributes: true, attributeFilter: ["class"] });
    // Sync on mount in case it changed between render and effect.
    setIsVivid(isPlayVivid());
    return () => observer.disconnect();
  }, []);

  return isVivid;
}

function isPlayVivid(): boolean {
  if (typeof document === "undefined") return false;
  const classes = document.documentElement.classList;
  return classes.contains("ui-play") && classes.contains("ui-play-vivid");
}
