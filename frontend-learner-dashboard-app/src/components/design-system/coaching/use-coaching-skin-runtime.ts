import { useEffect, useSyncExternalStore } from "react";
import { useCoachingTheme } from "@/hooks/use-coaching-theme";
import { hslChannelsToHex } from "@/lib/colour/contrast";
import { coachingBrandColours, type CoachingBrandColours } from "./brand-colours";

/**
 * Runs once at the app root. While the Coaching skin is on it keeps that skin's
 * brand shades on <html> in step with the institute's live colour
 * (--primary-500, written by the theme provider). With any other skin it adds
 * nothing. coaching-theme.css declares a plain fallback for the first paint.
 */
const VARS: Record<keyof CoachingBrandColours, string> = {
  header: "--coach-header",
  headerRaised: "--coach-header-raised",
  headerAccent: "--coach-header-accent",
  ink: "--coach-ink",
  soft: "--coach-soft",
  tint: "--coach-tint",
};

function subscribeToRootStyle(listener: () => void): () => void {
  const observer = new MutationObserver(listener);
  observer.observe(document.documentElement, { attributes: true, attributeFilter: ["style"] });
  return () => observer.disconnect();
}

const readPrimary = () => getComputedStyle(document.documentElement).getPropertyValue("--primary-500").trim();
const nothing = () => () => {};
const noBrand = () => "";

export function applyCoachingBrandVars(root: HTMLElement, primaryChannels: string | null): void {
  const colours = primaryChannels === null ? null : coachingBrandColours(hslChannelsToHex(primaryChannels));
  for (const key of Object.keys(VARS) as Array<keyof CoachingBrandColours>) {
    const name = VARS[key];
    const value = colours?.[key] ?? "";
    // Written only when it changes, so the style observer is not fed.
    if (root.style.getPropertyValue(name) === value) continue;
    if (value) root.style.setProperty(name, value);
    else root.style.removeProperty(name);
  }
}

export function useCoachingSkinRuntime(): void {
  const on = useCoachingTheme();
  const primary = useSyncExternalStore(on ? subscribeToRootStyle : nothing, on ? readPrimary : noBrand, noBrand);
  useEffect(() => {
    applyCoachingBrandVars(document.documentElement, on ? primary : null);
  }, [on, primary]);
}
