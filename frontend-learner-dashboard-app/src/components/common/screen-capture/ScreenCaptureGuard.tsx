import { useEffect, useMemo, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { EyeSlash } from "@phosphor-icons/react";
import { instituteSettingsCache } from "@/services/institute-settings-cache";
import { getInstituteDetails } from "@/services/signup-api";
import { getDecodedAccessTokenFromStorage } from "@/lib/auth/sessionUtility";
import {
  applyNativeCaptureBlock,
  captureProtectionFromRaw,
  currentCaptureSurface,
  isCaptureBlocked,
  isLessonPath,
  pickCaptureProtection,
  type ScreenCaptureProtectionData,
} from "@/lib/screen-capture-protection";

interface Identity {
  roles: string[];
  instituteId: string | null;
  cached: ScreenCaptureProtectionData | null;
}

/**
 * Whether captures are blocked for the signed-in user here, or `null` while that is not known yet
 * (so the native block is not switched off before the setting has loaded). Re-reads the token on
 * every route change, so it follows sign-in, sign-out and institute switches.
 */
function useCaptureBlocked(pathname: string, surface: ReturnType<typeof currentCaptureSurface>) {
  const [identity, setIdentity] = useState<Identity | null>(null);

  useEffect(() => {
    let mounted = true;
    (async () => {
      let next: Identity = { roles: [], instituteId: null, cached: null };
      try {
        const [cached, decoded, id] = await Promise.all([
          instituteSettingsCache.getCachedSettings(),
          getDecodedAccessTokenFromStorage(),
          instituteSettingsCache.getCachedInstituteId(),
        ]);
        const authorities = decoded?.authorities;
        let instituteId = id ?? null;
        let roles: string[] = [];
        if (authorities && typeof authorities === "object") {
          if (!instituteId) instituteId = Object.keys(authorities)[0] ?? null;
          const forInstitute = instituteId ? authorities[instituteId] : undefined;
          roles = forInstitute?.roles?.length
            ? forInstitute.roles
            : Object.values(authorities).flatMap((a) => (a as { roles?: string[] })?.roles ?? []);
        }
        next = { roles, instituteId: roles.length ? instituteId : null, cached: pickCaptureProtection(cached) };
      } catch {
        // Signed out or storage unavailable: nothing to protect for.
      }
      if (!mounted) return;
      setIdentity((prev) =>
        prev && JSON.stringify(prev) === JSON.stringify(next) ? prev : next
      );
    })();
    return () => {
      mounted = false;
    };
  }, [pathname]);

  const instituteId = identity?.instituteId ?? null;
  const { data: fresh, isLoading, isError } = useQuery({
    // Same key as the slide protection / download hooks, so one request serves all of them.
    queryKey: ["slide-download-institute-setting", instituteId],
    queryFn: () => getInstituteDetails(instituteId as string),
    enabled: !!instituteId,
    // Mounted at the root for every signed-in learner: one fetch per app load, not one per
    // window focus. Slide pages still refresh this key with their own 30 s staleness.
    staleTime: 5 * 60 * 1000,
    refetchOnWindowFocus: false,
    retry: 1,
  });

  const inLesson = isLessonPath(pathname);

  return useMemo<boolean | null>(() => {
    if (!identity) return null;
    if (!identity.instituteId) return false;
    const data = fresh?.setting != null ? captureProtectionFromRaw(fresh.setting) : identity.cached;
    // Not loaded yet, or the request failed with nothing cached: leave the native block as it is.
    if (!data && (isLoading || isError)) return null;
    return isCaptureBlocked(data, identity.roles, surface, inLesson);
  }, [identity, fresh, isLoading, isError, surface, inLesson]);
}

/** Apple keyboards take screenshots with Cmd+Shift+3/4/5; everyone else with Win / Alt / PrintScreen. */
function isApplePlatform(): boolean {
  const nav = navigator as Navigator & { userAgentData?: { platform?: string } };
  return /mac|iphone|ipad|ipod/i.test(nav.userAgentData?.platform || nav.platform || nav.userAgent);
}

type InputEventWithModifiers = KeyboardEvent | MouseEvent | TouchEvent;

/**
 * Keeps `setCovered` true whenever a capture may be happening. A web page cannot cancel the
 * operating system's screenshot keys (the OS takes the last key, 3/4/5, S, R or PrintScreen,
 * before the page sees it), so the page goes black as soon as the keys that START such a
 * shortcut are held, and stays black until the user is visibly back on the page:
 *   - Apple: Cmd+Shift (Cmd+Shift+3/4/5; with Ctrl it copies to the clipboard).
 *   - Windows/Linux: Win (Win+Shift+S Snipping Tool, Win+Alt+R / Win+G Game Bar, Win+PrintScreen)
 *     or Alt (Alt+PrintScreen).
 * Also covers the page while it is not the focused, visible window (Snipping Tool, screen-share
 * pickers and recorders take focus), on PrintScreen, and blocks the browser's Save page / Print.
 * Returns the cleanup.
 */
function watchCaptureAttempts(setCovered: (covered: boolean) => void): () => void {
  const apple = isApplePlatform();
  let holdUntil = 0;
  // When a capture shortcut was started; 0 = none in progress.
  let armedAt = 0;
  let wipeClipboard = false;

  const shortcutHeld = (e: InputEventWithModifiers) => {
    if (apple) return e.metaKey && e.shiftKey;
    // AltGr (Ctrl+Alt on Windows) types characters on many layouts: not a capture shortcut.
    if (e instanceof KeyboardEvent && e.getModifierState("AltGraph")) return false;
    const winKey = e instanceof KeyboardEvent && (e.key === "Meta" || e.key === "OS");
    return winKey || e.metaKey || e.altKey;
  };
  const copiesToClipboard = (e: KeyboardEvent) =>
    apple ? e.ctrlKey : e.shiftKey && (e.metaKey || e.key === "Meta" || e.key === "OS");
  // Keys that are only part of a shortcut, not its last key.
  const modifierKeys = new Set(["Meta", "OS", "Shift", "Alt", "Control", "AltGraph", "CapsLock", "Fn"]);
  // Last keys of the OS capture shortcuts. The OS normally swallows them; if one still reaches
  // the page, the capture may be happening anyway, so keep the cover.
  const isCaptureKey = (e: KeyboardEvent) =>
    apple
      ? ["Digit3", "Digit4", "Digit5", "Digit6"].includes(e.code)
      : e.key === "PrintScreen" || (e.metaKey && ["KeyS", "KeyR", "KeyG"].includes(e.code));

  const pageInUse = () => document.visibilityState === "visible" && document.hasFocus();
  const sync = () => setCovered(armedAt > 0 || Date.now() < holdUntil || !pageInUse());
  const wipe = () => {
    wipeClipboard = false;
    // Overwrite a screenshot the OS put on the clipboard, where the browser allows it.
    navigator.clipboard?.writeText(" ").catch(() => undefined);
  };
  const hold = (ms: number) => {
    holdUntil = Date.now() + ms;
    setCovered(true);
  };

  // Uncover only on the user's next pointer / key activity on the focused page, with the
  // shortcut keys released. Key-ups do not count: macOS shows its crosshair after the keys
  // are released, and the page gets no pointer events until that capture is over.
  const settle = (e: InputEventWithModifiers) => {
    if (!armedAt || Date.now() - armedAt < 600 || shortcutHeld(e) || !pageInUse()) return;
    armedAt = 0;
    if (wipeClipboard) wipe();
    sync();
  };

  const onKeyDown = (e: KeyboardEvent) => {
    if (e.key === "PrintScreen") {
      hold(2000);
      wipe();
      return;
    }
    if (shortcutHeld(e)) {
      // The page only sees the last key when the OS did not take it for a capture
      // (Cmd+Shift+Z, Cmd+Shift+arrows, Alt+Left...): an ordinary shortcut, so uncover now.
      if (!modifierKeys.has(e.key) && !isCaptureKey(e)) {
        armedAt = 0;
        wipeClipboard = false;
        sync();
        return;
      }
      if (!armedAt) armedAt = Date.now();
      if (copiesToClipboard(e)) wipeClipboard = true;
      sync();
      return;
    }
    // Save page and Print would take the content out: stop the browser's own dialogs.
    // (Only the browser default is cancelled; the app's own shortcut handlers still run.)
    const command = apple ? e.metaKey : e.ctrlKey;
    if (command && !e.shiftKey && !e.altKey && ["s", "p"].includes((e.key ?? "").toLowerCase())) {
      e.preventDefault();
    }
    settle(e);
  };
  // Windows only reports PrintScreen on key-up, after the OS has taken the screenshot.
  const onKeyUp = (e: KeyboardEvent) => {
    if (e.key === "PrintScreen") {
      hold(2000);
      wipe();
    }
  };
  const onActivity = (e: Event) => settle(e as InputEventWithModifiers);
  const onBlur = () => window.setTimeout(sync, 0);
  const activity = ["pointermove", "pointerdown", "wheel", "touchstart"] as const;

  sync();
  window.addEventListener("blur", onBlur);
  window.addEventListener("focus", sync);
  document.addEventListener("visibilitychange", sync);
  window.addEventListener("keydown", onKeyDown, true);
  window.addEventListener("keyup", onKeyUp, true);
  activity.forEach((type) => window.addEventListener(type, onActivity, { capture: true, passive: true }));
  // Leaving straight from an iframe fires no blur on this window, so also poll.
  const poll = window.setInterval(sync, 500);
  return () => {
    window.removeEventListener("blur", onBlur);
    window.removeEventListener("focus", sync);
    document.removeEventListener("visibilitychange", sync);
    window.removeEventListener("keydown", onKeyDown, true);
    window.removeEventListener("keyup", onKeyUp, true);
    activity.forEach((type) => window.removeEventListener(type, onActivity, { capture: true }));
    window.clearInterval(poll);
  };
}

/**
 * Web only: the black cover shown while a capture may be happening (see watchCaptureAttempts),
 * and blank printouts. Focus inside one of our own iframes (YouTube, PDF, live class) still
 * counts as focused.
 */
function WebCaptureBlackout() {
  const { t } = useTranslation("layoutCommonB");
  const [covered, setCovered] = useState(false);

  useEffect(() => watchCaptureAttempts(setCovered), []);

  return (
    <>
      <style>{"@media print { body { display: none !important; } }"}</style>
      {covered && (
        <div
          role="presentation"
          onClick={() => window.focus()}
          className="fixed inset-0 z-70 flex cursor-pointer flex-col items-center justify-center gap-3 bg-black p-6 text-center text-white"
        >
          <EyeSlash size={40} weight="regular" />
          <p className="text-base font-semibold">{t("screenCaptureGuard.title")}</p>
          <p className="max-w-sm text-sm text-neutral-300">{t("screenCaptureGuard.body")}</p>
        </div>
      )}
    </>
  );
}

/**
 * Applies the per-role "Block screenshots & screen recording" setting (Settings → Content
 * Protection) on whatever this app is running in. Mounted once at the root.
 */
export function ScreenCaptureGuard({ pathname }: { pathname: string }) {
  const surface = useMemo(currentCaptureSurface, []);
  const blocked = useCaptureBlocked(pathname, surface);

  useEffect(() => {
    if (blocked === null) return;
    void applyNativeCaptureBlock(blocked, surface);
  }, [blocked, surface]);

  // Inside a frame (the admin's Student Display preview) the frame never has focus while the
  // admin works in the parent page, so the blackout would hide the preview: top window only.
  if (surface !== "web" || !blocked || window.self !== window.top) return null;
  return <WebCaptureBlackout />;
}
