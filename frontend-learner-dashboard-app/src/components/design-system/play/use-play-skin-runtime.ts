import { useEffect, useSyncExternalStore } from "react";
import { usePlayTheme } from "@/hooks/use-play-theme";
import { hslChannelsToHex } from "@/lib/colour/contrast";
import { playBrandColours, playLineColours } from "./brand-colours";

/**
 * Runs once at the app root. While the Play skin is on it keeps the Play brand
 * shades on <html> in step with the institute's live colour (--primary-500,
 * written by the theme provider). With any other skin it adds nothing to <html>.
 *
 * play-theme.css declares a plain fallback for each of these under .ui-play, so
 * the first paint before this effect is still a usable colour.
 */
export const PLAY_BRAND_VARS = [
  "--play-brand",
  "--play-brand-fg",
  "--play-brand-deep",
  "--play-brand-ink",
  "--play-brand-soft",
  "--play-brand-tint",
  "--play-line",
  "--play-line-deep",
] as const;

function subscribeToRootStyle(listener: () => void): () => void {
  const observer = new MutationObserver(listener);
  observer.observe(document.documentElement, { attributes: true, attributeFilter: ["style"] });
  return () => observer.disconnect();
}

const readPrimary = () => getComputedStyle(document.documentElement).getPropertyValue("--primary-500").trim();
const nothing = () => () => {};
const noBrand = () => "";

/** Sets or clears a property only when it would change, so the style observer is not fed. */
function setVar(root: HTMLElement, name: string, value: string | null): void {
  const current = root.style.getPropertyValue(name);
  if (value === null) {
    if (current) root.style.removeProperty(name);
  } else if (current !== value) {
    root.style.setProperty(name, value);
  }
}

export function applyPlayBrandVars(root: HTMLElement, primaryChannels: string | null): void {
  const brand = primaryChannels === null ? null : playBrandColours(hslChannelsToHex(primaryChannels));
  const lines = playLineColours(brand);
  setVar(root, "--play-brand", brand?.fill ?? null);
  setVar(root, "--play-brand-fg", brand?.fg ?? null);
  setVar(root, "--play-brand-deep", brand?.deep ?? null);
  setVar(root, "--play-brand-ink", brand?.ink ?? null);
  setVar(root, "--play-brand-soft", brand?.soft ?? null);
  setVar(root, "--play-brand-tint", brand?.tint ?? null);
  setVar(root, "--play-line", lines?.line ?? null);
  setVar(root, "--play-line-deep", lines?.lineDeep ?? null);
}

export function usePlaySkinRuntime(): boolean {
  const on = usePlayTheme();
  const primary = useSyncExternalStore(on ? subscribeToRootStyle : nothing, on ? readPrimary : noBrand, noBrand);
  useEffect(() => {
    applyPlayBrandVars(document.documentElement, on ? primary : null);
  }, [on, primary]);
  return on;
}
