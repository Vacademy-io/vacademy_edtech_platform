import { toast } from 'sonner';

/**
 * Shows that an autosave failed, once. An autosave runs again after every change, so without this
 * the same sentence would come back with each attempt.
 */
export interface AutosaveFailureNotice {
    /** An autosave of the slide failed: shows `text`, unless it is what was last shown for it. */
    failed: (slideId: string, text: string) => void;
    /** A save of the slide went through, so a later failure is shown again. */
    saved: (slideId: string) => void;
}

export const createAutosaveFailureNotice = (): AutosaveFailureNotice => {
    const lastShown = new Map<string, string>();
    return {
        failed: (slideId, text) => {
            if (lastShown.get(slideId) === text) return;
            lastShown.set(slideId, text);
            toast.error(text);
        },
        saved: (slideId) => {
            lastShown.delete(slideId);
        },
    };
};
