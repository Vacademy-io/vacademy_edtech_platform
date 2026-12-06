import { create } from 'zustand';
import { readPanelWidth, writePanelWidth } from '@/components/vacademy-assistant/panel-width';

/** Which slide-out panel (if any) the right Assist Dock currently shows. */
export type AssistPanel =
    | 'none'
    | 'tutorials'
    | 'training'
    | 'webinars'
    | 'assistant'
    | 'support'
    | 'roadmap'
    | 'explore'
    | 'adminApp';

const MINIMIZED_KEY = 'assistDockMinimized';

function readMinimized(): boolean {
    try {
        return localStorage.getItem(MINIMIZED_KEY) === '1';
    } catch {
        return false;
    }
}

interface AssistDockState {
    panel: AssistPanel;
    setPanel: (panel: AssistPanel) => void;
    togglePanel: (panel: Exclude<AssistPanel, 'none'>) => void;
    /** A question handed to the assistant from elsewhere (e.g. the dashboard
     *  launch bar) — the assistant panel consumes and sends it on open. */
    pendingPrompt: string | null;
    askAssistant: (prompt: string) => void;
    clearPendingPrompt: () => void;
    /** The walkthrough currently open in the big viewer (null = closed). */
    activeTutorial: { file: string; title: string } | null;
    openTutorial: (file: string, title: string) => void;
    closeTutorial: () => void;
    /** Whether the right rail is collapsed to a small pull-tab. Persisted across sessions. */
    minimized: boolean;
    setMinimized: (minimized: boolean) => void;
    /** Per-role resolved visibility of the whole dock (ui.showAssistDock in
     *  display settings). null until AssistDock resolves it. Components that
     *  reserve space for the rail read it via useAssistDockVisible() so they
     *  stay in lockstep with the rail itself. */
    dockVisible: boolean | null;
    setDockVisible: (dockVisible: boolean) => void;
    /** Whether the floating assistant button is offered on this page (set by
     *  AssistantFab). Ignores the moments it steps aside while a panel is open,
     *  so layouts that leave room for it don't shift on open/close. */
    assistantFabEnabled: boolean;
    setAssistantFabEnabled: (enabled: boolean) => void;
    /** Page topic of the assistant tip on show (null = none); see vacademy-assistant/page-ask. */
    tipTopic: string | null;
    showTip: (topic: string) => void;
    clearTip: () => void;
    /** The panel was opened as a first-visit welcome: its empty state offers setup questions. */
    welcome: boolean;
    openWelcome: () => void;
    clearWelcome: () => void;
    /** "How may I help?" beside the floating button: a daily dashboard greeting, or after
     *  the user looks stuck (null = none); see vacademy-assistant/help-offer. */
    /** Width the user chose for the assistant side panel, in px (clamped when drawn). */
    assistantWidth: number;
    setAssistantWidth: (width: number) => void;
    helpOffer: HelpOfferReason | null;
    offerHelp: (reason: HelpOfferReason) => void;
    clearHelpOffer: () => void;
}

export type HelpOfferReason = 'dashboard' | 'stuck';

export const useAssistDock = create<AssistDockState>((set) => ({
    panel: 'none',
    setPanel: (panel) => set(panel === 'none' ? { panel } : { panel, helpOffer: null }),
    togglePanel: (panel) =>
        set((s) => (s.panel === panel ? { panel: 'none' } : { panel, helpOffer: null })),
    pendingPrompt: null,
    askAssistant: (prompt) => set({ panel: 'assistant', pendingPrompt: prompt, helpOffer: null }),
    clearPendingPrompt: () => set({ pendingPrompt: null }),
    activeTutorial: null,
    openTutorial: (file, title) => set({ activeTutorial: { file, title } }),
    closeTutorial: () => set({ activeTutorial: null }),
    dockVisible: null,
    setDockVisible: (dockVisible) => set({ dockVisible }),
    assistantFabEnabled: false,
    setAssistantFabEnabled: (assistantFabEnabled) => set({ assistantFabEnabled }),
    tipTopic: null,
    showTip: (tipTopic) => set({ tipTopic }),
    clearTip: () => set({ tipTopic: null }),
    welcome: false,
    openWelcome: () => set({ panel: 'assistant', welcome: true, tipTopic: null, helpOffer: null }),
    clearWelcome: () => set({ welcome: false }),
    assistantWidth: readPanelWidth(),
    setAssistantWidth: (assistantWidth) => {
        writePanelWidth(assistantWidth);
        set({ assistantWidth });
    },
    helpOffer: null,
    offerHelp: (helpOffer) => set({ helpOffer }),
    clearHelpOffer: () => set({ helpOffer: null }),
    minimized: readMinimized(),
    setMinimized: (minimized) => {
        try {
            localStorage.setItem(MINIMIZED_KEY, minimized ? '1' : '0');
        } catch {
            // private mode / storage disabled — the preference just won't persist
        }
        set({ minimized });
    },
}));
