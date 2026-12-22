import { useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { EyeSlash } from '@phosphor-icons/react';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { GET_INSITITUTE_SETTINGS } from '@/constants/urls';
import { getInstituteId } from '@/constants/helper';
import { getRolesForCurrentInstitute } from '@/lib/auth/instituteUtils';
import {
    applyNativeCaptureBlock,
    currentCaptureSurface,
    isCaptureBlocked,
    SCREEN_CAPTURE_PROTECTION_QUERY_KEY,
    SCREEN_CAPTURE_PROTECTION_SETTING_KEY,
    type ScreenCaptureProtectionData,
} from '@/lib/screen-capture-protection';

const fetchSetting = async (): Promise<ScreenCaptureProtectionData | null> => {
    const response = await authenticatedAxiosInstance({
        method: 'GET',
        url: GET_INSITITUTE_SETTINGS,
        params: { instituteId: getInstituteId(), settingKey: SCREEN_CAPTURE_PROTECTION_SETTING_KEY },
        timeout: 8000,
    });
    const data = response.data?.data;
    return data && typeof data === 'object' ? data : null;
};

/**
 * Web only: black out the page whenever it is not the focused, visible window (Snipping Tool,
 * screen-share pickers and recorders all take focus), on PrintScreen and when printing. Focus
 * inside one of our own iframes still counts as focused. Best effort: a browser cannot stop an
 * OS screenshot of a focused page.
 */
function WebCaptureBlackout() {
    const { t } = useTranslation('screenCaptureGuard');
    const [covered, setCovered] = useState(false);

    useEffect(() => {
        let holdUntil = 0;
        const pageInUse = () => document.visibilityState === 'visible' && document.hasFocus();
        const sync = () => setCovered(Date.now() < holdUntil || !pageInUse());
        const hold = (ms: number) => {
            holdUntil = Date.now() + ms;
            setCovered(true);
        };

        const onBlur = () => window.setTimeout(sync, 0);
        const onKey = (e: KeyboardEvent) => {
            const macShot = e.metaKey && e.shiftKey && ['3', '4', '5'].includes(e.key);
            if (e.key === 'PrintScreen' || macShot) {
                hold(2000);
                // Overwrite the copied screenshot where the browser allows it.
                navigator.clipboard?.writeText(' ').catch(() => undefined);
            }
        };

        sync();
        window.addEventListener('blur', onBlur);
        window.addEventListener('focus', sync);
        document.addEventListener('visibilitychange', sync);
        window.addEventListener('keydown', onKey, true);
        window.addEventListener('keyup', onKey, true);
        // Leaving straight from an iframe fires no blur on this window, so also poll.
        const poll = window.setInterval(sync, 500);
        return () => {
            window.removeEventListener('blur', onBlur);
            window.removeEventListener('focus', sync);
            document.removeEventListener('visibilitychange', sync);
            window.removeEventListener('keydown', onKey, true);
            window.removeEventListener('keyup', onKey, true);
            window.clearInterval(poll);
        };
    }, []);

    return (
        <>
            <style>{'@media print { body { display: none !important; } }'}</style>
            {covered && (
                <div
                    role="presentation"
                    onClick={() => window.focus()}
                    className="fixed inset-0 z-popover-above-top-modal flex cursor-pointer flex-col items-center justify-center gap-3 bg-black p-6 text-center text-white"
                >
                    <EyeSlash size={40} weight="regular" />
                    <p className="text-base font-semibold">{t('title')}</p>
                    <p className="max-w-sm text-sm text-neutral-300">{t('body')}</p>
                </div>
            )}
        </>
    );
}

/**
 * Applies the per-role "Block screenshots & screen recording" setting (Settings → Content
 * Protection) to the signed-in staff member: Android admin app = FLAG_SECURE, web = blackout.
 * Mounted once at the root; re-reads roles on every route change (sign-in, institute switch).
 */
export function ScreenCaptureGuard({ pathname }: { pathname: string }) {
    const surface = useMemo(currentCaptureSurface, []);
    // Roles come from the access-token cookie, so read them again on every route change.
    const roles = useMemo(() => getRolesForCurrentInstitute(), [pathname]); // eslint-disable-line react-hooks/exhaustive-deps
    const signedIn = roles.length > 0;

    const instituteId = signedIn ? getInstituteId() : null;
    const { data } = useQuery({
        // Prefix shared with the settings card, whose save invalidates this at once.
        queryKey: [SCREEN_CAPTURE_PROTECTION_QUERY_KEY, instituteId],
        queryFn: fetchSetting,
        enabled: signedIn,
        // Mounted at the root for every staff member: one fetch per load, not per window focus.
        staleTime: 5 * 60 * 1000,
        refetchOnWindowFocus: false,
        retry: 1,
    });

    // null = not known yet (loading, or the request failed): leave the native block as it is.
    // A successful read of an unset key gives `null` data, which resolves to "not blocked".
    const blocked: boolean | null = !signedIn
        ? false
        : data === undefined
          ? null
          : isCaptureBlocked(data, roles, surface);

    useEffect(() => {
        if (blocked === null) return;
        void applyNativeCaptureBlock(blocked);
    }, [blocked]);

    // Inside a frame the page never has focus while the user works in the parent: top window only.
    if (surface !== 'web' || !blocked || window.self !== window.top) return null;
    return <WebCaptureBlackout />;
}
