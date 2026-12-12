/**
 * Zoom's embedded room sends the presenter back through a leave link and BBB through its exit link,
 * but Google Meet and Zoho run in a tab of their own that we cannot see into. What we can see is the
 * tab itself: when the presenter closes it, they are done with the class, so the tutor feedback form
 * for that class is offered, exactly as it is after a BBB or Zoom class.
 *
 * Only a tab this browser just opened for a class the user started is watched, so the form never
 * appears on login or on an old class. The watch lives in memory: after a reload it is gone, and the
 * remark is filled on the attendance sheet instead.
 */
export const HOSTED_CLASS_ENDED_EVENT = 'vacademy:hosted-class-ended';

export interface HostedClassEnded {
    scheduleId: string;
}

const POLL_MS = 2000;
// A tab left open all day is not a finished class; stop looking after this long.
const GIVE_UP_MS = 12 * 60 * 60 * 1000;

const isClosed = (tab: Window): boolean => {
    try {
        return tab.closed;
    } catch {
        return true;
    }
};

/** Tells the admin layout that the presenter's class tab was closed. No-op without a tab handle. */
export function watchHostedClassTab(scheduleId: string, tab: Window | null | undefined): void {
    if (!scheduleId || !tab || typeof window === 'undefined') return;
    const startedAt = Date.now();
    const timer = window.setInterval(() => {
        if (!isClosed(tab)) {
            if (Date.now() - startedAt > GIVE_UP_MS) window.clearInterval(timer);
            return;
        }
        window.clearInterval(timer);
        window.dispatchEvent(
            new CustomEvent<HostedClassEnded>(HOSTED_CLASS_ENDED_EVENT, { detail: { scheduleId } })
        );
    }, POLL_MS);
}
