/**
 * "Start" on a live class opens the class in a new tab. When the browser's pop-up blocker stops
 * that tab, the teacher used to see nothing happen at all. Now the start flow reports the block
 * here, and ClassPopupBlockedHost (mounted once in the admin layout) shows a dialog with an
 * "Open class now" button, which always works because it is a fresh click, plus the steps to
 * allow pop-ups for this site in the browser the teacher is using.
 */
export const CLASS_POPUP_BLOCKED_EVENT = 'vacademy:class-popup-blocked';

export interface ClassPopupBlocked {
    /** The class link that could not be opened. */
    url: string;
}

/** Asks the admin layout to show the "pop-up blocked" dialog for this class link. */
export function announceClassPopupBlocked(url: string): void {
    if (typeof window === 'undefined' || !url) return;
    window.dispatchEvent(
        new CustomEvent<ClassPopupBlocked>(CLASS_POPUP_BLOCKED_EVENT, { detail: { url } })
    );
}

/** Which set of "allow pop-ups" steps fits this browser. */
export type PopupBrowser =
    | 'edge'
    | 'chrome'
    | 'safariMac'
    | 'safariIos'
    | 'chromeIos'
    | 'chromeAndroid'
    | 'firefox'
    | 'other';

export function detectPopupBrowser(
    userAgent: string = typeof navigator !== 'undefined' ? navigator.userAgent : '',
    maxTouchPoints: number = typeof navigator !== 'undefined' ? navigator.maxTouchPoints || 0 : 0
): PopupBrowser {
    const ua = userAgent || '';
    // iPadOS Safari reports itself as a Mac; only the touch screen tells them apart.
    const ios = /iPhone|iPad|iPod/.test(ua) || (/Macintosh/.test(ua) && maxTouchPoints > 1);
    if (ios) return /CriOS\//.test(ua) ? 'chromeIos' : 'safariIos';
    if (/\b(Firefox|FxiOS)\//.test(ua)) return 'firefox';
    if (/\bEdg(e|A)?\//.test(ua)) return 'edge';
    if (/\b(Chrome|Chromium)\//.test(ua)) return /Android/.test(ua) ? 'chromeAndroid' : 'chrome';
    if (/\bSafari\//.test(ua) && /Macintosh/.test(ua)) return 'safariMac';
    return 'other';
}
