import { useEffect, useSyncExternalStore } from "react";
import { useFunTheme } from "@/hooks/use-fun-theme";
import { BRANDED_FUN_VARIANTS, useFunVariant } from "@/hooks/use-fun-variant";
import { hslChannelsToHex } from "@/lib/colour/contrast";
import { clinicPanelColours, funBrandColours } from "./brand-colours";

/**
 * Runs once at the app root. While the Fun skin is on it loads the skin's fonts
 * (useFunTheme) and keeps --fun-brand, --fun-brand-tint and --fun-brand-lip on
 * <html> in step with the institute's live brand. With any other skin it adds
 * nothing to <html> and makes no request.
 */
export const FUN_BRAND_VARS = ["--fun-brand", "--fun-brand-tint", "--fun-brand-lip"] as const;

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

export function applyFunBrandVars(root: HTMLElement, primaryChannels: string | null, clinic = false): void {
  const colours = primaryChannels === null ? null : funBrandColours(hslChannelsToHex(primaryChannels));
  setVar(root, "--fun-brand", colours?.solid ?? null);
  setVar(root, "--fun-brand-tint", colours?.tint ?? null);
  setVar(root, "--fun-brand-lip", colours?.lip ?? null);
  // Clinic's deep panels: the brand, darkened only as far as white text needs.
  const panel = clinic && colours ? clinicPanelColours(colours.solid) : null;
  setVar(root, "--clinic-deep", panel?.deep ?? null);
  setVar(root, "--clinic-glow", panel?.glow ?? null);
}

export function useFunSkinRuntime(): boolean {
  const on = useFunTheme();
  // Most Fun variants (Neon City, Stage, Calm, Pulse) keep their own action
  // colour, so the institute brand is not written over it; Clinic takes the
  // brand, as plain Fun does. This also loads the variant's faces.
  const variant = useFunVariant();
  const branded = on && (variant === null || BRANDED_FUN_VARIANTS.includes(variant));
  const primary = useSyncExternalStore(branded ? subscribeToRootStyle : nothing, branded ? readPrimary : noBrand, noBrand);
  useEffect(() => {
    applyFunBrandVars(document.documentElement, branded ? primary : null, variant === "clinic");
  }, [branded, primary, variant]);
  return on;
}
