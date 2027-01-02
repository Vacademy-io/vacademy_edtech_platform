import { create } from 'zustand';

/**
 * Open state of the global search palette. The palette is mounted once (in the
 * category rail, where the role-filtered sidebar items live); the top bar search
 * box, the rail icon and the ⌘K / "/" shortcuts all open it through this store.
 */
interface GlobalSearchState {
    open: boolean;
    setOpen: (open: boolean) => void;
    toggle: () => void;
    /** Whether a palette is mounted (the top bar hides its box when there is none). */
    mounted: boolean;
    setMounted: (mounted: boolean) => void;
}

export const useGlobalSearch = create<GlobalSearchState>((set) => ({
    open: false,
    setOpen: (open) => set({ open }),
    toggle: () => set((s) => ({ open: !s.open })),
    mounted: false,
    setMounted: (mounted) => set({ mounted }),
}));

/** True when the key event comes from a place the user is typing in. */
export function isTypingTarget(target: EventTarget | null): boolean {
    const el = target as HTMLElement | null;
    if (!el) return false;
    const tag = el.tagName;
    return tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || el.isContentEditable;
}
