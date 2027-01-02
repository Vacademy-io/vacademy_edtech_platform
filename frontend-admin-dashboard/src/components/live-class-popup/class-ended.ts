/**
 * "Start" on a class whose room has closed asks before opening a new one. The question used to be a
 * window.confirm: it froze this page while the blank tab opened by the click was still in front, so
 * the teacher saw only an empty page and never the question. Now the start flow asks here, and
 * ClassEndedHost (mounted once in the admin layout) shows it as a normal dialog.
 */
export const CLASS_ENDED_EVENT = 'vacademy:class-ended';

export interface ClassEnded {
    /** Opens a new room. Called inside the dialog's click, so its tab is not blocked. */
    startAgain: () => void;
}

/** Asks the admin layout to show the "class has ended, start again?" dialog. */
export function askToStartAgain(startAgain: () => void): void {
    if (typeof window === 'undefined') return;
    window.dispatchEvent(
        new CustomEvent<ClassEnded>(CLASS_ENDED_EVENT, { detail: { startAgain } })
    );
}
