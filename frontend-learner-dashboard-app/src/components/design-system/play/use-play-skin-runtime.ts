import { useEffect, useSyncExternalStore } from "react";
import { usePlayTheme } from "@/hooks/use-play-theme";
import { usePlayVividTheme } from "@/hooks/use-play-vivid-theme";
import { hslChannelsToHex } from "@/lib/colour/contrast";
import { playBrandColours, playLineColours, playVividColours } from "./brand-colours";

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

/**
 * Written only while Play proper (ui-play-vivid) is on: the brand's tinted
 * card (surface, edge, lip) and the hero's own button. Cleaner Play never
 * carries these.
 */
export const PLAY_VIVID_VARS = [
  "--play-brand-wash",
  "--play-brand-edge",
  "--play-brand-lip",
  "--play-pop",
  "--play-pop-fg",
  "--play-pop-deep",
  "--play-pop-chip",
  "--play-pop-chip-fg",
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

/**
 * `vivid` is Play proper. It takes the same six brand shades, with two
 * differences (brand text a touch darker so it reads on the tinted card, and
 * the card line in the brand's hue instead of a near-grey), and adds the
 * shades in PLAY_VIVID_VARS. Without it the result is exactly what Cleaner
 * Play has always been given.
 */
export function applyPlayBrandVars(root: HTMLElement, primaryChannels: string | null, vivid = false): void {
  const brandHex = primaryChannels === null ? null : hslChannelsToHex(primaryChannels);
  const brand = playBrandColours(brandHex);
  const lines = playLineColours(brand);
  const more = vivid ? playVividColours(brandHex) : null;
  setVar(root, "--play-brand", brand?.fill ?? null);
  setVar(root, "--play-brand-fg", brand?.fg ?? null);
  setVar(root, "--play-brand-deep", brand?.deep ?? null);
  setVar(root, "--play-brand-ink", more?.ink ?? brand?.ink ?? null);
  setVar(root, "--play-brand-soft", brand?.soft ?? null);
  setVar(root, "--play-brand-tint", brand?.tint ?? null);
  setVar(root, "--play-line", more?.line ?? lines?.line ?? null);
  setVar(root, "--play-line-deep", more?.lineDeep ?? lines?.lineDeep ?? null);
  setVar(root, "--play-brand-wash", more?.wash ?? null);
  setVar(root, "--play-brand-edge", more?.edge ?? null);
  setVar(root, "--play-brand-lip", more?.lip ?? null);
  setVar(root, "--play-pop", more?.pop ?? null);
  setVar(root, "--play-pop-fg", more?.popFg ?? null);
  setVar(root, "--play-pop-deep", more?.popDeep ?? null);
  setVar(root, "--play-pop-chip", more?.popChip ?? null);
  setVar(root, "--play-pop-chip-fg", more?.popChipFg ?? null);
}

export function usePlaySkinRuntime(): boolean {
  const on = usePlayTheme();
  const vivid = usePlayVividTheme();
  const primary = useSyncExternalStore(on ? subscribeToRootStyle : nothing, on ? readPrimary : noBrand, noBrand);
  useEffect(() => {
    applyPlayBrandVars(document.documentElement, on ? primary : null, on && vivid);
  }, [on, vivid, primary]);
  return on;
}
