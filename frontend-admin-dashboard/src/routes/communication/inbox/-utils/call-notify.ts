/**
 * Desktop notification for a call that rings while the admin is on another tab or app.
 * Needs the browser's permission, which can only be asked after a click, so it is requested when
 * someone opens the call dialog or presses Answer. Without permission this does nothing.
 */

export function ensureNotificationPermission() {
    if (typeof Notification === 'undefined' || Notification.permission !== 'default') return;
    try {
        void Notification.requestPermission();
    } catch {
        // Older browsers use a callback form; not worth supporting for an optional extra.
    }
}

/** Shown only when the page is not in front. Clicking it brings the admin back. */
export function notifyIncomingCall(title: string, body: string, tag: string) {
    if (typeof Notification === 'undefined' || Notification.permission !== 'granted') return;
    if (typeof document !== 'undefined' && document.visibilityState === 'visible') return;
    try {
        const n = new Notification(title, { body, tag, requireInteraction: true });
        n.onclick = () => {
            window.focus();
            n.close();
        };
        // WhatsApp stops ringing after a minute at most.
        setTimeout(() => n.close(), 60_000);
    } catch {
        // Some mobile browsers only allow notifications from a service worker.
    }
}
