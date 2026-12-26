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

/** Apple keyboards take screenshots with Cmd+Shift+3/4/5; everyone else with Win / Alt / PrintScreen. */
function isApplePlatform(): boolean {
    const nav = navigator as Navigator & { userAgentData?: { platform?: string } };
    return /mac|iphone|ipad|ipod/i.test(
        nav.userAgentData?.platform || nav.platform || nav.userAgent
    );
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
        if (e instanceof KeyboardEvent && e.getModifierState('AltGraph')) return false;
        const winKey = e instanceof KeyboardEvent && (e.key === 'Meta' || e.key === 'OS');
        return winKey || e.metaKey || e.altKey;
    };
    const copiesToClipboard = (e: KeyboardEvent) =>
        apple ? e.ctrlKey : e.shiftKey && (e.metaKey || e.key === 'Meta' || e.key === 'OS');
    // Keys that are only part of a shortcut, not its last key.
    const modifierKeys = new Set([
        'Meta',
        'OS',
        'Shift',
        'Alt',
        'Control',
        'AltGraph',
        'CapsLock',
        'Fn',
    ]);
    // Last keys of the OS capture shortcuts. The OS normally swallows them; if one still reaches
    // the page, the capture may be happening anyway, so keep the cover.
    const isCaptureKey = (e: KeyboardEvent) =>
        apple
            ? ['Digit3', 'Digit4', 'Digit5', 'Digit6'].includes(e.code)
            : e.key === 'PrintScreen' || (e.metaKey && ['KeyS', 'KeyR', 'KeyG'].includes(e.code));

    const pageInUse = () => document.visibilityState === 'visible' && document.hasFocus();
    const sync = () => setCovered(armedAt > 0 || Date.now() < holdUntil || !pageInUse());
    const wipe = () => {
        wipeClipboard = false;
        // Overwrite a screenshot the OS put on the clipboard, where the browser allows it.
        navigator.clipboard?.writeText(' ').catch(() => undefined);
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
        if (e.key === 'PrintScreen') {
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
        if (
            command &&
            !e.shiftKey &&
            !e.altKey &&
            ['s', 'p'].includes((e.key ?? '').toLowerCase())
        ) {
            e.preventDefault();
        }
        settle(e);
    };
    // Windows only reports PrintScreen on key-up, after the OS has taken the screenshot.
    const onKeyUp = (e: KeyboardEvent) => {
        if (e.key === 'PrintScreen') {
            hold(2000);
            wipe();
        }
    };
    const onActivity = (e: Event) => settle(e as InputEventWithModifiers);
    const onBlur = () => window.setTimeout(sync, 0);
    const activity = ['pointermove', 'pointerdown', 'wheel', 'touchstart'] as const;

    sync();
    window.addEventListener('blur', onBlur);
    window.addEventListener('focus', sync);
    document.addEventListener('visibilitychange', sync);
    window.addEventListener('keydown', onKeyDown, true);
    window.addEventListener('keyup', onKeyUp, true);
    activity.forEach((type) =>
        window.addEventListener(type, onActivity, { capture: true, passive: true })
    );
    // Leaving straight from an iframe fires no blur on this window, so also poll.
    const poll = window.setInterval(sync, 500);
    return () => {
        window.removeEventListener('blur', onBlur);
        window.removeEventListener('focus', sync);
        document.removeEventListener('visibilitychange', sync);
        window.removeEventListener('keydown', onKeyDown, true);
        window.removeEventListener('keyup', onKeyUp, true);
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
    const { t } = useTranslation('screenCaptureGuard');
    const [covered, setCovered] = useState(false);

    useEffect(() => watchCaptureAttempts(setCovered), []);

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
