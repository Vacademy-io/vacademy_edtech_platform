/**
 * Vacademy Meet (BBB) inside the native admin app, with native screen sharing.
 *
 * Tablet browsers have no getDisplayMedia, so a teacher on an iPad or Android tablet cannot share
 * their screen from Safari/Chrome. App builds that ship the `VacademyMeet` native plugin open the
 * class in their own meeting screen instead. That screen has a "Share screen" button backed by
 * the OS screen capture (iOS broadcast extension / Android MediaProjection), and the share reaches
 * students and the recording the same way a laptop share does.
 *
 * Returns false, so the caller keeps its existing "open the join URL" behaviour, everywhere else:
 *   - the web dashboard (not native);
 *   - app binaries built before the plugin existed but running newer OTA JavaScript;
 *   - flavors that do not include the plugin (Evalezy, the Classroom panel app);
 *   - a join URL on a host the native side does not allow, or any plugin error.
 */
import { Capacitor, registerPlugin } from '@capacitor/core';
import { isNative } from './platform';

interface VacademyMeetOpenResult {
    opened: boolean;
    /** Why the native side declined, e.g. 'host-not-allowed'. Diagnostic only. */
    reason?: string;
}

interface VacademyMeetPlugin {
    open(options: { url: string }): Promise<VacademyMeetOpenResult>;
}

const PLUGIN_NAME = 'VacademyMeet';
const VacademyMeet = registerPlugin<VacademyMeetPlugin>(PLUGIN_NAME);

export function isInAppMeetingAvailable(): boolean {
    return isNative() && Capacitor.isPluginAvailable(PLUGIN_NAME);
}

/** Opens a BBB join URL in the app's own meeting screen. True only when that screen opened. */
export async function openInAppMeeting(url: string | null | undefined): Promise<boolean> {
    if (!isInAppMeetingAvailable()) return false;
    const trimmed = (url ?? '').trim();
    if (!/^https:\/\//i.test(trimmed)) return false;
    try {
        const result = await VacademyMeet.open({ url: trimmed });
        if (result?.opened === true) return true;
        console.warn('[VacademyMeet] in-app class declined, opening externally:', result?.reason);
        return false;
    } catch (err) {
        console.warn('[VacademyMeet] in-app class failed, opening externally', err);
        return false;
    }
}
