import { create } from 'zustand';

/** How the assistant uses the portal: it clicks, it points and you click, or it only answers. */
export type AgentMode = 'do' | 'show' | 'tell';

export interface AgentApproval {
    label: string;
    resolve: (allowed: boolean) => void;
}

interface AgentState {
    mode: AgentMode;
    /** The element the assistant is working on (spotlit), with a short note. */
    target: Element | null;
    note: string | null;
    /** Where the assistant's cursor is (viewport px). */
    cursor: { x: number; y: number } | null;
    /** A click that changes data, waiting for the admin. */
    approval: AgentApproval | null;
    setMode: (mode: AgentMode) => void;
    spotlight: (target: Element | null, note?: string | null) => void;
    moveCursor: (cursor: { x: number; y: number } | null) => void;
    ask: (label: string) => Promise<boolean>;
    answer: (allowed: boolean) => void;
    clear: () => void;
}

export const useAgentStore = create<AgentState>((set, get) => ({
    mode: 'do',
    target: null,
    note: null,
    cursor: null,
    approval: null,
    setMode: (mode) => set({ mode }),
    spotlight: (target, note = null) => set({ target, note }),
    moveCursor: (cursor) => set({ cursor }),
    ask: (label) =>
        new Promise<boolean>((resolve) => {
            get().approval?.resolve(false);
            set({ approval: { label, resolve } });
        }),
    answer: (allowed) => {
        const pending = get().approval;
        set({ approval: null });
        pending?.resolve(allowed);
    },
    clear: () => {
        get().approval?.resolve(false);
        set({ target: null, note: null, cursor: null, approval: null });
    },
}));
