import { create } from 'zustand';

/**
 * Whether the root APP_OVERLAY announcement host (AppOverlayHost) is showing
 * something, and whether it has finished deciding. Lets other auto-opening
 * pop-ups (e.g. the dashboard fee-dues pop-up) wait their turn instead of
 * stacking on top of a full-screen announcement.
 */
interface AppOverlayStore {
    /** An announcement overlay is on screen right now. */
    open: boolean;
    /** The host finished loading (shown something or decided there is nothing). */
    checked: boolean;
    setOpen: (open: boolean) => void;
    setChecked: () => void;
}

export const useAppOverlayStore = create<AppOverlayStore>((set) => ({
    open: false,
    checked: false,
    setOpen: (open) => set({ open }),
    setChecked: () => set({ checked: true }),
}));
