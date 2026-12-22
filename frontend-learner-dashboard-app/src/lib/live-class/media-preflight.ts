import { Capacitor } from "@capacitor/core";

/**
 * Camera / microphone check before an in-app class opens.
 *
 * An in-app class runs in a frame that borrows the portal's own camera and mic
 * permission (BBB_FRAME_ALLOW). If the learner once clicked "Block", the browser
 * remembers it and BBB fails inside the frame with no useful message, on every
 * class, until they find the site setting themselves. Checking here lets the
 * class view show the exact fix for their browser and continue on its own once
 * they allow it.
 *
 * Only "denied" counts as blocked. "prompt" is fine (BBB asks), and anything we
 * cannot read (Firefox has no camera/microphone permission query; native shells
 * grant before the class opens) is treated as fine too, so this never stops a
 * class it cannot be sure about.
 */

export type MediaDevice = "camera" | "microphone";
export type BrowserKind = "edge" | "chrome" | "firefox" | "safari" | "other";

const DEVICES: MediaDevice[] = ["camera", "microphone"];

export function detectBrowser(): BrowserKind {
  if (typeof navigator === "undefined") return "other";
  const ua = navigator.userAgent || "";
  if (/\bEdg(e|A|iOS)?\//.test(ua)) return "edge";
  if (/\b(Firefox|FxiOS)\//.test(ua)) return "firefox";
  if (/\b(Chrome|CriOS|Chromium)\//.test(ua)) return "chrome";
  if (/\bSafari\//.test(ua)) return "safari";
  return "other";
}

async function queryPermission(device: MediaDevice): Promise<PermissionStatus | null> {
  try {
    if (!navigator.permissions?.query) return null;
    return await navigator.permissions.query({ name: device as PermissionName });
  } catch {
    return null;
  }
}

/** The devices the browser has blocked for this site (empty when unknown). */
export async function blockedMediaDevices(): Promise<MediaDevice[]> {
  if (typeof window === "undefined" || Capacitor.isNativePlatform()) return [];
  const statuses = await Promise.all(DEVICES.map(queryPermission));
  return DEVICES.filter((_, i) => statuses[i]?.state === "denied");
}

/**
 * Calls `onChange` whenever the camera or mic permission for this site changes
 * (e.g. the learner flips it to Allow from the address bar). Returns a cleanup.
 */
export function watchMediaPermissions(onChange: () => void): () => void {
  let cancelled = false;
  const statuses: PermissionStatus[] = [];
  void Promise.all(DEVICES.map(queryPermission)).then((list) => {
    if (cancelled) return;
    for (const s of list) {
      if (!s) continue;
      s.addEventListener("change", onChange);
      statuses.push(s);
    }
  });
  return () => {
    cancelled = true;
    for (const s of statuses) s.removeEventListener("change", onChange);
  };
}
