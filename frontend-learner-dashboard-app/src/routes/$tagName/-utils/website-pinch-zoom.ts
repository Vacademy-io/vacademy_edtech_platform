import { useEffect } from "react";
import { Capacitor } from "@capacitor/core";
import { holdZoomableViewport } from "../-components/commerce/logic/viewport";

/** iPhone, iPod, and iPad (which calls itself a Mac, but has a touch screen). */
const isAppleTouchDevice = (): boolean =>
  /iPad|iPhone|iPod/.test(navigator.userAgent) ||
  (navigator.platform === "MacIntel" && navigator.maxTouchPoints > 1);

/**
 * Whether a website page may take the app's zoom lock off in this browser.
 *
 * Not in the native apps: they keep their app-like feel. Not on iPhone and iPad:
 * Safari there allows pinch zoom whatever the page asks, and `maximum-scale=1` is
 * what stops it from zooming in by itself each time a small form field is tapped.
 */
export const canUnlockPinchZoom = (): boolean =>
  typeof navigator !== "undefined" && !Capacitor.isNativePlatform() && !isAppleTouchDevice();

/**
 * Pinch zoom on a public website page. The document locks it (index.html) for the
 * learner app; a visitor reading a site must be able to enlarge text and pictures.
 * The app's own setting comes back when the visitor moves on to an app screen.
 * `active` is false where the component is not drawing a website page (a course page
 * shown inside the learner app).
 */
export function useWebsitePinchZoom(active = true): void {
  useEffect(() => (active && canUnlockPinchZoom() ? holdZoomableViewport() : undefined), [active]);
}
