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

  return useMemo<boolean | null>(() => {
    if (!identity) return null;
    if (!identity.instituteId) return false;
    const data = fresh?.setting != null ? captureProtectionFromRaw(fresh.setting) : identity.cached;
    // Not loaded yet, or the request failed with nothing cached: leave the native block as it is.
    if (!data && (isLoading || isError)) return null;
    return isCaptureBlocked(data, identity.roles, surface);
  }, [identity, fresh, isLoading, isError, surface]);
}

/**
 * Web only: black out the page whenever it is not the focused, visible window (Snipping Tool,
 * screen-share pickers and recorders all take focus), on PrintScreen and when printing.
 * Focus inside one of our own iframes (YouTube, PDF, live class) still counts as focused.
 */
function WebCaptureBlackout() {
  const { t } = useTranslation("layoutCommonB");
  const [covered, setCovered] = useState(false);

  useEffect(() => {
    let holdUntil = 0;
    const pageInUse = () => document.visibilityState === "visible" && document.hasFocus();
    const sync = () => setCovered(Date.now() < holdUntil || !pageInUse());
    const hold = (ms: number) => {
      holdUntil = Date.now() + ms;
      setCovered(true);
    };

    const onBlur = () => window.setTimeout(sync, 0);
    const onKey = (e: KeyboardEvent) => {
      const macShot = e.metaKey && e.shiftKey && ["3", "4", "5"].includes(e.key);
      if (e.key === "PrintScreen" || macShot) {
        hold(2000);
        // Overwrite the copied screenshot where the browser allows it.
        navigator.clipboard?.writeText(" ").catch(() => undefined);
      }
    };

    sync();
    window.addEventListener("blur", onBlur);
    window.addEventListener("focus", sync);
    document.addEventListener("visibilitychange", sync);
    window.addEventListener("keydown", onKey, true);
    window.addEventListener("keyup", onKey, true);
    // Leaving straight from an iframe fires no blur on this window, so also poll.
    const poll = window.setInterval(sync, 500);
    return () => {
      window.removeEventListener("blur", onBlur);
      window.removeEventListener("focus", sync);
      document.removeEventListener("visibilitychange", sync);
      window.removeEventListener("keydown", onKey, true);
      window.removeEventListener("keyup", onKey, true);
      window.clearInterval(poll);
    };
  }, []);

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
