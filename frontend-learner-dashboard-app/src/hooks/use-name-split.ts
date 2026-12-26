import { useEffect, useState } from "react";
import { instituteSettingsCache } from "@/services/institute-settings-cache";
import { getInstituteDetails } from "@/services/signup-api";
import {
    NAME_SPLIT_OFF,
    readNameSplitFromSettings,
    rememberNameSplit,
    type NameSplitSetting,
} from "@/lib/name-split";

/**
 * The institute's "Separate first and last name" setting
 * (setting.NAME_SPLIT_SETTING.data). Same two-tier read as useCouponsEnabled:
 * the persistent settings cache for the first paint, then the public
 * institute-details endpoint so it also works before login and picks up a
 * freshly flipped toggle. Fails closed (off).
 */

const LIVE_FETCH_TTL_MS = 30_000;
const liveFetchCache = new Map<string, { value: NameSplitSetting; ts: number }>();

export const fetchNameSplitSetting = async (instituteId: string): Promise<NameSplitSetting> => {
    const cached = liveFetchCache.get(instituteId);
    if (cached && Date.now() - cached.ts < LIVE_FETCH_TTL_MS) return cached.value;
    try {
        const details = await getInstituteDetails(instituteId);
        const value = readNameSplitFromSettings((details as { setting?: unknown })?.setting);
        liveFetchCache.set(instituteId, { value, ts: Date.now() });
        rememberNameSplit(instituteId, value);
        return value;
    } catch {
        return NAME_SPLIT_OFF;
    }
};

/**
 * @param instituteId the institute a public form belongs to; defaults to the
 *        institute recorded in the settings cache.
 */
export const useNameSplit = (instituteId?: string | null): NameSplitSetting => {
    const [setting, setSetting] = useState<NameSplitSetting>(NAME_SPLIT_OFF);

    useEffect(() => {
        let cancelled = false;
        (async () => {
            if (!instituteId) {
                try {
                    const settings = await instituteSettingsCache.getCachedSettings();
                    if (cancelled) return;
                    const fromCache = readNameSplitFromSettings(settings);
                    if (fromCache.enabled) {
                        rememberNameSplit(await instituteSettingsCache.getCachedInstituteId(), fromCache);
                        setSetting(fromCache);
                    }
                } catch {
                    // the live read below still runs
                }
            }
            const id = instituteId || (await instituteSettingsCache.getCachedInstituteId());
            if (cancelled || !id) return;
            const live = await fetchNameSplitSetting(id);
            if (!cancelled) setSetting(live);
        })();
        return () => {
            cancelled = true;
        };
    }, [instituteId]);

    return setting;
};
