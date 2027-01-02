import { act, fireEvent, render, renderHook, screen } from '@testing-library/react';
import type { ReactNode } from 'react';
import { createInstance } from 'i18next';
import { I18nextProvider } from 'react-i18next';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import copy from '../../../../../public/locales/en/dashboardIndex.json';
import { useAssistDock } from '@/components/assist-dock/store';
import { AssistantHelpOffer, HELP_OFFER_VISIBLE_MS } from '../../AssistantHelpOffer';
import {
    HOP_PAGES,
    REPEAT_CLICKS,
    STUCK_GAP_MS,
    canOffer,
    offerHelpIfIdle,
    useHelpOffers,
} from '../../help-offer';
import {
    PANEL_COMPACT_WIDTH,
    PANEL_DEFAULT_WIDTH,
    PANEL_MIN_WIDTH,
    clampPanelWidth,
    isWide,
    readPanelWidth,
    wideWidth,
} from '../../panel-width';

let pathname = '/dashboard';

vi.mock('@tanstack/react-router', () => ({
    useRouterState: ({ select }: { select: (s: unknown) => unknown }) =>
        select({ location: { pathname } }),
}));
vi.mock('@/lib/auth/sessionUtility', () => ({
    getTokenFromCookie: () => 'token',
    getTokenDecodedData: () => ({ fullname: 'Asha Verma' }),
}));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: { get: vi.fn(), post: vi.fn() } }));

const offer = copy.assistant.helpOffer;
const i18n = createInstance();
void i18n.init({
    lng: 'en',
    resources: { en: { dashboardIndex: copy } },
    interpolation: { escapeValue: false },
});
const wrap = ({ children }: { children: ReactNode }) => (
    <I18nextProvider i18n={i18n}>{children}</I18nextProvider>
);

if (typeof globalThis.localStorage === 'undefined' || !globalThis.localStorage) {
    const store = new Map<string, string>();
    Object.defineProperty(globalThis, 'localStorage', {
        configurable: true,
        value: {
            getItem: (k: string) => store.get(k) ?? null,
            setItem: (k: string, v: string) => void store.set(k, String(v)),
            removeItem: (k: string) => void store.delete(k),
            clear: () => store.clear(),
        },
    });
}

beforeEach(() => {
    localStorage.clear();
    pathname = '/manage-students/students-list';
    useAssistDock.setState({
        panel: 'none',
        assistantFabEnabled: true,
        tipTopic: null,
        helpOffer: false,
        welcome: false,
        activeTutorial: null,
        pendingPrompt: null,
    });
});
afterEach(() => {
    vi.useRealTimers();
});

describe('panel width', () => {
    it('opens wide by default and remembers what the user chose', () => {
        expect(readPanelWidth()).toBe(PANEL_DEFAULT_WIDTH);
        expect(isWide(PANEL_DEFAULT_WIDTH)).toBe(true);
        localStorage.setItem('assistantPanelWidth', '700');
        expect(readPanelWidth()).toBe(700);
    });

    it('keeps an earlier shrink as the compact width', () => {
        localStorage.setItem('assistantPanelExpanded', '0');
        expect(readPanelWidth()).toBe(PANEL_COMPACT_WIDTH);
        expect(isWide(PANEL_COMPACT_WIDTH)).toBe(false);
    });

    it('never lets the panel squeeze the page or get too narrow', () => {
        expect(clampPanelWidth(100, 1440)).toBe(PANEL_MIN_WIDTH);
        expect(clampPanelWidth(5000, 1440)).toBe(1440 - 480);
        expect(clampPanelWidth(5000, 800)).toBe(PANEL_MIN_WIDTH);
        expect(wideWidth(1440)).toBe(720);
        expect(wideWidth(1000)).toBe(520);
    });
});

describe('help offer rules', () => {
    it('offers help when stuck at most once per gap', () => {
        const now = Date.now();
        expect(offerHelpIfIdle(now)).toBe(true);
        expect(useAssistDock.getState().helpOffer).toBe(true);
        useAssistDock.setState({ helpOffer: false });
        expect(offerHelpIfIdle(now + 1000)).toBe(false);
        expect(offerHelpIfIdle(now + STUCK_GAP_MS)).toBe(true);
    });

    it('never shows over the panel, a tip, the welcome or when the assistant is unavailable', () => {
        for (const state of [
            { panel: 'assistant' as const },
            { tipTopic: 'leads' },
            { welcome: true },
            { assistantFabEnabled: false },
        ]) {
            useAssistDock.setState({ panel: 'none', tipTopic: null, welcome: false, assistantFabEnabled: true, ...state });
            expect(offerHelpIfIdle()).toBe(false);
        }
        expect(useAssistDock.getState().helpOffer).toBe(false);
    });

    it('opening the panel clears the offer', () => {
        useAssistDock.setState({ helpOffer: true });
        useAssistDock.getState().setPanel('assistant');
        expect(useAssistDock.getState().helpOffer).toBe(false);
    });
});

describe('detecting a stuck user', () => {
    it('stays quiet on the home page, however long it is open or often it is clicked', () => {
        vi.useFakeTimers();
        pathname = '/dashboard';
        renderHook(() => useHelpOffers(true));
        const button = document.createElement('button');
        document.body.append(button);
        for (let i = 0; i < REPEAT_CLICKS; i++) fireEvent.click(button);
        act(() => void vi.advanceTimersByTime(HELP_OFFER_VISIBLE_MS));
        expect(useAssistDock.getState().helpOffer).toBe(false);
        button.remove();
    });

    it('waits for the next page when the hopping ends on the home page', () => {
        const { rerender } = renderHook(() => useHelpOffers(true));
        for (let i = 1; i < HOP_PAGES - 1; i++) {
            pathname = `/page-${i}`;
            rerender();
        }
        pathname = '/dashboard';
        rerender();
        expect(useAssistDock.getState().helpOffer).toBe(false);
        pathname = '/assessment/assessment-list';
        rerender();
        expect(useAssistDock.getState().helpOffer).toBe(true);
    });

    it('offers help after hopping between pages', () => {
        const { rerender } = renderHook(() => useHelpOffers(true));
        for (let i = 1; i < HOP_PAGES; i++) {
            pathname = `/page-${i}`;
            rerender();
        }
        expect(useAssistDock.getState().helpOffer).toBe(true);
    });

    it('offers help after clicking the same thing again and again, but not in a text box', () => {
        pathname = '/audience-manager/recent-leads';
        renderHook(() => useHelpOffers(true));
        const input = document.createElement('input');
        const button = document.createElement('button');
        document.body.append(input, button);
        for (let i = 0; i < REPEAT_CLICKS; i++) fireEvent.click(input);
        expect(useAssistDock.getState().helpOffer).toBe(false);
        for (let i = 0; i < REPEAT_CLICKS; i++) fireEvent.click(button);
        expect(useAssistDock.getState().helpOffer).toBe(true);
        input.remove();
        button.remove();
    });

    it('does nothing while the assistant is not offered', () => {
        const { rerender } = renderHook(() => useHelpOffers(false));
        for (let i = 1; i <= HOP_PAGES; i++) {
            pathname = `/page-${i}`;
            rerender();
        }
        expect(useAssistDock.getState().helpOffer).toBe(false);
    });
});

describe('the offer card', () => {
    it('says how may I help by name and sends a typed question to the chat', () => {
        useAssistDock.setState({ helpOffer: true });
        render(<AssistantHelpOffer />, { wrapper: wrap });
        expect(screen.getByText('Hi Asha, how may I help?')).toBeInTheDocument();
        expect(screen.getByText(offer.stuck)).toBeInTheDocument();
        fireEvent.change(screen.getByLabelText(offer.inputLabel), {
            target: { value: 'How do I add a counsellor?' },
        });
        fireEvent.click(screen.getByRole('button', { name: offer.send }));
        expect(useAssistDock.getState()).toMatchObject({
            panel: 'assistant',
            pendingPrompt: 'How do I add a counsellor?',
            helpOffer: false,
        });
    });

    it('opens the chat when sent empty, closes itself, and can be turned off', () => {
        vi.useFakeTimers();
        useAssistDock.setState({ helpOffer: true });
        const { unmount } = render(<AssistantHelpOffer />, { wrapper: wrap });
        expect(screen.getByText(offer.stuck)).toBeInTheDocument();
        act(() => void vi.advanceTimersByTime(HELP_OFFER_VISIBLE_MS));
        expect(useAssistDock.getState().helpOffer).toBe(false);
        unmount();

        act(() => useAssistDock.setState({ helpOffer: true }));
        render(<AssistantHelpOffer />, { wrapper: wrap });
        fireEvent.click(screen.getByRole('button', { name: offer.send }));
        expect(useAssistDock.getState().panel).toBe('assistant');

        act(() => useAssistDock.setState({ panel: 'none', helpOffer: true }));
        fireEvent.click(screen.getByRole('button', { name: offer.stop }));
        expect(useAssistDock.getState().helpOffer).toBe(false);
        expect(canOffer(Date.now() + STUCK_GAP_MS)).toBe(false);
    });
});
