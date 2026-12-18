import { create } from 'zustand';
import type { BlogPostTemplate } from '../-services/blog-service';

/**
 * Blog posts are managed from inside the Website Builder (a full-screen
 * dialog over the sites list or the site editor), not on a page of their
 * own. `postId` picks the face: null = list, 'new' = create, else edit.
 * With no post open, `view` picks posts or topics (the Topics tab is hidden
 * until BLOG_TOPICS_TAB_VISIBLE is on).
 */

/** What a new post starts with when it is written from a suggested topic. */
export interface BlogDraftPrefill {
    title: string;
    category?: string | null;
    template?: BlogPostTemplate;
    tags?: string[];
    /** The topic it came from: linked to the post once the draft is saved. */
    topicId: string;
}

export type BlogManagerView = 'posts' | 'topics';

interface BlogManagerState {
    isOpen: boolean;
    postId: string | null;
    view: BlogManagerView;
    prefill: BlogDraftPrefill | null;
    open: (postId?: string | null, prefill?: BlogDraftPrefill | null) => void;
    showList: () => void;
    setView: (view: BlogManagerView) => void;
    clearPrefill: () => void;
    close: () => void;
}

export const useBlogManagerStore = create<BlogManagerState>((set) => ({
    isOpen: false,
    postId: null,
    view: 'posts',
    prefill: null,
    open: (postId = null, prefill = null) => set({ isOpen: true, postId, prefill }),
    showList: () => set({ postId: null, prefill: null }),
    setView: (view) => set({ view }),
    clearPrefill: () => set({ prefill: null }),
    close: () => set({ isOpen: false, postId: null, prefill: null }),
}));
