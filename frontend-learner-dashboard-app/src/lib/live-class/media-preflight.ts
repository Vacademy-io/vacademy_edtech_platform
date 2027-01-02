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

/**
 * Why a camera or mic the browser allows still does not work:
 * - osBlocked: the computer's own privacy settings stop the browser (macOS
 *   Privacy & Security, Windows camera/microphone privacy); Chrome and Edge
 *   say so in the error ("Permission denied by system");
 * - inUse: the device could not be started, usually because another app
 *   (Zoom, Teams, the Camera app) is holding it.
 * In the class these look the same: the mic or camera button does nothing.
 * A missing device is not reported: a learner without a camera joined fine
 * before and still does.
 */
export type DeviceProblemReason = "osBlocked" | "inUse";
export interface DeviceProblem {
  reason: DeviceProblemReason;
  devices: MediaDevice[];
}
export type DeviceOs = "mac" | "windows" | "other";

export function detectOs(): DeviceOs {
  if (typeof navigator === "undefined") return "other";
  const ua = navigator.userAgent || "";
  // iPadOS reports a Mac user agent; only the touch screen tells them apart.
  if (/Macintosh/.test(ua) && (navigator.maxTouchPoints || 0) <= 1) return "mac";
  if (/Windows/.test(ua)) return "windows";
  return "other";
}

const PROBE_TIMEOUT_MS = 5_000;
const REASON_ORDER: DeviceProblemReason[] = ["osBlocked", "inUse"];

function reasonFor(error: unknown): DeviceProblemReason | null {
  const { name, message } = (error as { name?: string; message?: string } | null) ?? {};
  // Only a refusal the browser blames on the system. Safari uses the same error for
  // other reasons (page in the background, …), so anything else is left to the class.
  if (name === "NotAllowedError") return /system/i.test(message ?? "") ? "osBlocked" : null;
  if (name === "NotReadableError" || name === "TrackStartError" || name === "AbortError") return "inUse";
  return null;
}

/** Opens one device for a moment and closes it again. Null when it works or we cannot tell. */
async function tryDevice(device: MediaDevice): Promise<DeviceProblemReason | null> {
  let request: Promise<MediaStream>;
  try {
    request = navigator.mediaDevices.getUserMedia(device === "camera" ? { video: true } : { audio: true });
  } catch (error) {
    return reasonFor(error);
  }
  let timer: ReturnType<typeof setTimeout> | undefined;
  const timedOut = new Promise<"timeout">((resolve) => {
    timer = setTimeout(() => resolve("timeout"), PROBE_TIMEOUT_MS);
  });
  try {
    const result = await Promise.race([request, timedOut]);
    if (result === "timeout") {
      // A slow device driver: let the class try it. Release it if it opens later.
      request.then((s) => s.getTracks().forEach((t) => t.stop())).catch(() => undefined);
      return null;
    }
    result.getTracks().forEach((t) => t.stop());
    return null;
  } catch (error) {
    return reasonFor(error);
  } finally {
    clearTimeout(timer);
  }
}

/**
 * Checks, before an in-app class opens, that the camera and mic this site is
 * already allowed to use really open. Only "granted" devices are tried, so this
 * never shows a permission prompt of its own and never changes what happens on
 * a first class (the class asks as before). Both are tried at once and released
 * at once, so the class can open them straight after; a slow device never holds
 * the class up for more than a few seconds. Web only: the apps check through
 * their own permission step. Anything it cannot be sure about lets the class open.
 */
export async function probeMediaDevices(): Promise<DeviceProblem | null> {
  if (typeof window === "undefined" || Capacitor.isNativePlatform()) return null;
  if (typeof document !== "undefined" && document.visibilityState === "hidden") return null;
  if (!navigator.mediaDevices?.getUserMedia) return null;
  const statuses = await Promise.all(DEVICES.map(queryPermission));
  const granted = DEVICES.filter((_, i) => statuses[i]?.state === "granted");
  if (granted.length === 0) return null;
  const reasons = await Promise.all(granted.map(tryDevice));
  const reason = REASON_ORDER.find((r) => reasons.includes(r));
  return reason ? { reason, devices: granted.filter((_, i) => reasons[i] === reason) } : null;
}
