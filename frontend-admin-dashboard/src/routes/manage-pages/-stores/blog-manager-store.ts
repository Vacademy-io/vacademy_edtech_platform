import { create } from 'zustand';

/**
 * Blog posts are managed from inside the Website Builder (a full-screen
 * dialog over the sites list or the site editor), not on a page of their
 * own. `postId` picks the face: null = list (or the Blog engine when
 * `engine` is set), 'new' = create, else edit.
 */
interface BlogManagerState {
    isOpen: boolean;
    postId: string | null;
    engine: boolean;
    open: (postId?: string | null) => void;
    showList: () => void;
    showEngine: () => void;
    close: () => void;
}

export const useBlogManagerStore = create<BlogManagerState>((set) => ({
    isOpen: false,
    postId: null,
    engine: false,
    open: (postId = null) => set({ isOpen: true, postId, engine: false }),
    showList: () => set({ postId: null, engine: false }),
    showEngine: () => set({ isOpen: true, postId: null, engine: true }),
    close: () => set({ isOpen: false, postId: null, engine: false }),
}));
