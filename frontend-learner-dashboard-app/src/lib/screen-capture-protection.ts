import { Capacitor } from "@capacitor/core";
import { PrivacyScreen } from "@capacitor-community/privacy-screen";
import { effectiveRoleKey, normalizeRoleKey } from "@/constants/slide-download-permission";

/**
 * Screenshot / screen-recording block, per role, set in admin Settings → Content Protection.
 *
 * Stored under SCREEN_CAPTURE_PROTECTION_SETTING as
 *   { version: 1, roles: { LEARNER: { enabled, mobile, desktop, web }, ... } }
 * No entry (or enabled !== true) = captures allowed: the default is OFF.
 *
 * What "blocked" means per surface:
 *  - mobile  (Android / iOS app, phones and tablets): PrivacyScreen → FLAG_SECURE on Android, the
 *            secure-layer trick on iOS. Screenshots and recordings come out black.
 *  - desktop (Windows / Mac app): BrowserWindow.setContentProtection via the shell
 *            (electron/src/preload.ts `screenCapture`). The window is black / missing in captures.
 *  - web     (any browser): a browser cannot stop OS screenshots. Best effort only: the page goes
 *            black whenever it loses focus or is hidden, on PrintScreen, and when printing.
 */
export const SCREEN_CAPTURE_PROTECTION_SETTING_KEY = "SCREEN_CAPTURE_PROTECTION_SETTING";

export type CaptureSurface = "mobile" | "desktop" | "web";

export interface CaptureRoleRule {
  enabled?: boolean;
  mobile?: boolean;
  desktop?: boolean;
  web?: boolean;
}

export interface ScreenCaptureProtectionData {
  version?: number;
  roles?: Record<string, CaptureRoleRule>;
}

export function currentCaptureSurface(): CaptureSurface {
  const platform = Capacitor.getPlatform();
  if (platform === "android" || platform === "ios") return "mobile";
  if (platform === "electron") return "desktop";
  return "web";
}

/** The setting out of the institute's settings map (`{ KEY: { data } }`, optionally under `setting`). */
export function pickCaptureProtection(
  map: Record<string, unknown> | null | undefined
): ScreenCaptureProtectionData | null {
  if (!map || typeof map !== "object") return null;
  const inner =
    (map as { setting?: unknown }).setting && typeof (map as { setting?: unknown }).setting === "object"
      ? ((map as { setting: Record<string, unknown> }).setting)
      : map;
  const entry = inner[SCREEN_CAPTURE_PROTECTION_SETTING_KEY] as { data?: unknown } | undefined;
  const data = entry?.data;
  return data && typeof data === "object" ? (data as ScreenCaptureProtectionData) : null;
}

/** Same, from the raw `setting` JSON string the institute details carry. */
export function captureProtectionFromRaw(raw: string | null | undefined): ScreenCaptureProtectionData | null {
  if (!raw) return null;
  try {
    return pickCaptureProtection(JSON.parse(raw));
  } catch {
    return null;
  }
}

function ruleBlocks(rule: CaptureRoleRule | undefined, surface: CaptureSurface): boolean {
  // A platform left unset counts as covered once the role's switch is on.
  return !!rule && rule.enabled === true && rule[surface] !== false;
}

/**
 * Resolved from the single most privileged role the user holds (ADMIN > TEACHER > LEARNER), like
 * slide download and right-click protection. Users with only custom roles: blocked if any of
 * their roles blocks.
 */
export function isCaptureBlocked(
  data: ScreenCaptureProtectionData | null,
  roleNames: string[],
  surface: CaptureSurface
): boolean {
  const roles = data?.roles;
  if (!roles || typeof roles !== "object") return false;
  const canonical = roleNames.map(normalizeRoleKey).filter(Boolean);
  const effective = effectiveRoleKey(canonical);
  if (effective) return ruleBlocks(roles[effective], surface);
  return canonical.some((r) => ruleBlocks(roles[r], surface));
}

interface ElectronScreenCapture {
  version: number;
  setProtected(protect: boolean): Promise<void>;
}

function electronScreenCapture(): ElectronScreenCapture | null {
  const shell = (window as unknown as { vacademyShell?: { screenCapture?: ElectronScreenCapture } })
    .vacademyShell;
  const sc = shell?.screenCapture;
  return sc && typeof sc.version === "number" && sc.version >= 1 ? sc : null;
}

/**
 * Turns the native block on or off. Never throws. Web has nothing native to switch.
 * Desktop shells older than the `screenCapture` bridge keep their hard-coded protection on.
 */
export async function applyNativeCaptureBlock(blocked: boolean, surface: CaptureSurface): Promise<void> {
  try {
    if (surface === "mobile") {
      if (blocked) await PrivacyScreen.enable();
      else await PrivacyScreen.disable();
    } else if (surface === "desktop") {
      await electronScreenCapture()?.setProtected(blocked);
    }
  } catch {
    // Plugin or bridge missing on this build: nothing more to do.
  }
}
