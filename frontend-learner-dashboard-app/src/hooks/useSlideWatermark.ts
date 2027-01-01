import { useEffect, useMemo, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Preferences } from "@capacitor/preferences";
import { instituteSettingsCache } from "@/services/institute-settings-cache";
import { getInstituteDetails } from "@/services/signup-api";
import { getDecodedAccessTokenFromStorage } from "@/lib/auth/sessionUtility";
import {
  isWatermarkOn,
  pickWatermark,
  watermarkFromRaw,
  watermarkText,
  type SlideWatermarkData,
  type WatermarkIdentity,
} from "@/lib/slide-watermark";

interface Viewer {
  roles: string[];
  instituteId: string | null;
  cached: SlideWatermarkData | null;
  text: string;
}

/** The text to draw over lessons for the signed-in user, or "" when there should be none. */
export function useSlideWatermark(): string {
  const [viewer, setViewer] = useState<Viewer | null>(null);

  useEffect(() => {
    let mounted = true;
    (async () => {
      try {
        const [cached, decoded, id, stored] = await Promise.all([
          instituteSettingsCache.getCachedSettings(),
          getDecodedAccessTokenFromStorage(),
          instituteSettingsCache.getCachedInstituteId(),
          Preferences.get({ key: "StudentDetails" }),
        ]);
        const authorities = decoded?.authorities;
        if (!authorities || typeof authorities !== "object") return;
        const instituteId = id ?? Object.keys(authorities)[0] ?? null;
        const own = instituteId ? authorities[instituteId]?.roles : undefined;
        const roles = own?.length
          ? own
          : Object.values(authorities).flatMap((a) => (a as { roles?: string[] })?.roles ?? []);
        let details: WatermarkIdentity | null = null;
        try {
          const parsed = stored.value ? JSON.parse(stored.value) : null;
          details = Array.isArray(parsed) ? parsed[0] : parsed;
        } catch {
          // Unreadable copy: the token's own name is used.
        }
        const token = decoded as unknown as { fullname?: string; full_name?: string; username?: string };
        const text = watermarkText({
          full_name: details?.full_name || token.fullname || token.full_name,
          mobile_number: details?.mobile_number,
          username: details?.username || token.username,
        });
        if (mounted) setViewer({ roles, instituteId, cached: pickWatermark(cached), text });
      } catch {
        // Signed out or storage unavailable: no one to name.
      }
    })();
    return () => {
      mounted = false;
    };
  }, []);

  const { data: fresh } = useQuery({
    // Same key as the other protection hooks, so one request serves all of them.
    queryKey: ["slide-download-institute-setting", viewer?.instituteId ?? null],
    queryFn: () => getInstituteDetails(viewer?.instituteId as string),
    enabled: !!viewer?.instituteId,
    staleTime: 30 * 1000,
    retry: 1,
  });

  return useMemo(() => {
    if (!viewer) return "";
    const data = fresh?.setting != null ? watermarkFromRaw(fresh.setting) : viewer.cached;
    return isWatermarkOn(data, viewer.roles) ? viewer.text : "";
  }, [viewer, fresh]);
}
