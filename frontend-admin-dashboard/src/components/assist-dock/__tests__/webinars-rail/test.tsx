import { fireEvent, render, screen } from '@testing-library/react';
import { createInstance } from 'i18next';
import { I18nextProvider } from 'react-i18next';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import copy from '../../../../../public/locales/en/assistDock.json';
import { AssistDock } from '../../AssistDock';
import { useAssistDock } from '../../store';
import type { WebinarDto } from '@/services/webinars';

const state = vi.hoisted(() => {
    // Node's unconfigured Web Storage global shadows happy-dom's, leaving
    // `localStorage` undefined in this environment; install an in-memory one.
    const store = new Map<string, string>();
    Object.defineProperty(globalThis, 'localStorage', {
        value: {
            getItem: (k: string) => (store.has(k) ? (store.get(k) as string) : null),
            setItem: (k: string, v: string) => void store.set(k, String(v)),
            removeItem: (k: string) => void store.delete(k),
            clear: () => store.clear(),
        },
        configurable: true,
        writable: true,
    });
    return { rows: [] as WebinarDto[] };
});
const NOW = Date.parse('2026-12-04T12:00:00Z');

vi.mock('@tanstack/react-router', () => ({
    useRouterState: ({ select }: { select: (s: { location: { pathname: string } }) => unknown }) =>
        select({ location: { pathname: '/dashboard' } }),
}));
vi.mock('@/lib/auth/sessionUtility', () => ({
    getTokenFromCookie: () => 'token',
    isTokenExpired: () => false,
}));
vi.mock('@/lib/auth/instituteUtils', () => ({
    getActiveRoleDisplaySettingsKey: () => 'ADMIN_DISPLAY_SETTINGS',
}));
vi.mock('@/services/display-settings', () => ({
    DISPLAY_SETTINGS_UPDATED_EVENT: 'display-settings-updated',
    getDisplaySettingsFromCache: () => ({ ui: { showAssistDock: true } }),
    getDisplaySettingsWithFallback: async () => ({ ui: { showAssistDock: true } }),
}));
vi.mock('@/services/support', () => ({ useSupportConfig: () => ({ data: undefined }) }));
vi.mock('@/services/roadmap', () => ({
    useRoadmapMeta: () => ({ data: undefined }),
    useRoadmap: () => ({ data: undefined, isPending: false, isFetching: false }),
}));
vi.mock('@/services/webinars', async (importOriginal) => ({
    ...(await importOriginal<typeof import('@/services/webinars')>()),
    useWebinars: () => ({
        data: state.rows,
        isPending: false,
        isFetching: false,
        isError: false,
        refetch: vi.fn(),
    }),
    useWebinarClock: () => NOW,
}));
vi.mock('@/components/common/support/SupportPanel', () => ({ SupportPanel: () => null }));
vi.mock('../../RoadmapViewer', () => ({ RoadmapViewer: () => null }));
vi.mock('../../ExploreViewer', () => ({ ExploreViewer: () => null }));
vi.mock('../../AdminAppViewer', () => ({ AdminAppViewer: () => null }));
vi.mock('../../TrainingViewer', () => ({ TrainingViewer: () => null }));
vi.mock('../../WebinarsPanel', () => ({
    WebinarsPanel: () => null,
    LiveDot: () => <span data-testid="live-dot" />,
}));

const i18n = createInstance();
void i18n.init({
    lng: 'en',
    resources: { en: { assistDock: copy } },
    interpolation: { escapeValue: false },
});

function webinar(id: string, startsAt: string): WebinarDto {
    return {
        id,
        title: id,
        description: null,
        startsAt,
        endsAt: new Date(Date.parse(startsAt) + 60 * 60 * 1000).toISOString(),
        joinUrl: null,
        recordingUrl: null,
        active: true,
    };
}

const PAST = webinar('past', '2026-11-27T11:30:00Z');
const LIVE = webinar('live', '2026-12-04T11:30:00Z');
/** 6 days 23 h 30 min after NOW. */
const NEXT = webinar('next', '2026-12-11T11:30:00Z');
/** 30 min after NOW. */
const SOON = webinar('soon', '2026-12-04T12:30:00Z');

function renderDock() {
    return render(
        <I18nextProvider i18n={i18n}>
            <AssistDock />
        </I18nextProvider>
    );
}

const upcomingAria = (time: string) => copy.webinarUpcomingAria.replace('{{time}}', time);

beforeEach(() => {
    // Only Date: the countdown reads Date.now(); its interval stays on real timers.
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(NOW);
    localStorage.clear();
    useAssistDock.setState({ panel: 'none', minimized: false });
});

afterEach(() => {
    vi.useRealTimers();
});

describe('Webinars rail button', () => {
    it('glows and counts down while a webinar is coming up', () => {
        state.rows = [PAST, NEXT];
        renderDock();
        const button = screen.getByRole('button', { name: upcomingAria('6d 23h') });
        expect(button.textContent).toBe(`${copy.webinars}6d 23h`);
        expect(button.querySelector('[data-pulse]')?.getAttribute('data-pulse')).toBe('true');
        expect(screen.queryByTestId('live-dot')).toBeNull();
    });

    it('stops pulsing (steady light) once the admin opens Webinars, and remembers it', () => {
        state.rows = [NEXT];
        const { unmount } = renderDock();
        fireEvent.click(screen.getByRole('button', { name: upcomingAria('6d 23h') }));
        expect(useAssistDock.getState().panel).toBe('webinars');
        const button = screen.getByRole('button', { name: upcomingAria('6d 23h') });
        expect(button.querySelector('[data-pulse]')?.getAttribute('data-pulse')).toBe('false');

        // Next page load: still seen.
        unmount();
        renderDock();
        expect(
            screen
                .getByRole('button', { name: upcomingAria('6d 23h') })
                .querySelector('[data-pulse]')
                ?.getAttribute('data-pulse')
        ).toBe('false');
    });

    it('pulses again in the last hour, even if it was seen', () => {
        localStorage.setItem('webinarUpcomingSeenId', 'soon');
        state.rows = [SOON];
        renderDock();
        const button = screen.getByRole('button', { name: upcomingAria('30m') });
        expect(button.textContent).toBe(`${copy.webinars}30m`);
        expect(button.querySelector('[data-pulse]')?.getAttribute('data-pulse')).toBe('true');
    });

    it('a newly added webinar pulses even after an older one was seen', () => {
        localStorage.setItem('webinarUpcomingSeenId', 'an-older-webinar');
        state.rows = [NEXT];
        renderDock();
        const button = screen.getByRole('button', { name: upcomingAria('6d 23h') });
        expect(button.querySelector('[data-pulse]')?.getAttribute('data-pulse')).toBe('true');
    });

    it('swaps the light and countdown for LIVE once the webinar starts', () => {
        state.rows = [LIVE, NEXT];
        renderDock();
        const button = screen.getByRole('button', { name: copy.webinarLiveAria });
        expect(button.textContent).toBe(copy.webinarLive);
        expect(button.querySelector('[data-pulse]')).toBeNull();
        expect(screen.getByTestId('live-dot')).toBeTruthy();
    });

    it('shows nothing extra with only past webinars', () => {
        state.rows = [PAST];
        renderDock();
        const button = screen.getByRole('button', { name: copy.webinars });
        expect(button.textContent).toBe(copy.webinars);
        expect(button.querySelector('[data-pulse]')).toBeNull();
    });

    it('shows the light on the collapsed pull-tab too', () => {
        state.rows = [NEXT];
        useAssistDock.setState({ minimized: true });
        renderDock();
        const tab = screen.getByRole('button', { name: copy.expandGuidesAndSupport });
        expect(tab.querySelector('[data-pulse]')?.getAttribute('data-pulse')).toBe('true');
    });
});
