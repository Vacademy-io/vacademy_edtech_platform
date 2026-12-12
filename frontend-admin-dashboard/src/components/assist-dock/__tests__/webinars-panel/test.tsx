import {
    act,
    fireEvent,
    render,
    renderHook,
    screen,
    waitFor,
    within,
} from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import axios from 'axios';
import { createInstance } from 'i18next';
import { I18nextProvider } from 'react-i18next';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import copy from '../../../../../public/locales/en/webinarsPanel.json';
import { WebinarsPanel } from '../../WebinarsPanel';
import {
    countdownParts,
    safeLink,
    useWebinarClock,
    webinarPhase,
    webinarRailState,
    type WebinarDto,
} from '@/services/webinars';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { copyTextToClipboard } from '@/lib/clipboard';
import { getOrCreateShortLink } from '@/services/short-link';
import { toast } from 'sonner';

vi.mock('@/lib/auth/axiosInstance', () => ({ default: { get: vi.fn() } }));
vi.mock('axios', async (importOriginal) => ({
    ...(await importOriginal<typeof import('axios')>()),
    default: { get: vi.fn() },
}));
vi.mock('@/constants/urls', () => ({
    BASE_URL: 'https://api.example',
    WEBINARS_BASE_URL: '/webinars',
    GET_PUBLIC_URL_PUBLIC: 'https://api.example/media-service/public/get-public-url',
}));
vi.mock('@/native/platform', () => ({ isNative: () => false }));
vi.mock('sonner', () => ({ toast: { info: vi.fn(), error: vi.fn(), success: vi.fn() } }));
vi.mock('@/lib/clipboard', () => ({ copyTextToClipboard: vi.fn() }));
vi.mock('@/services/short-link', () => ({
    SHORT_LINK_SOURCE: { WEBINAR_INVITE: 'WEBINAR_INVITE' },
    getOrCreateShortLink: vi.fn(),
    toShortCodeHint: (id: string) => `hint-${id}`,
}));

const i18n = createInstance();
void i18n.init({
    lng: 'en',
    resources: { en: { webinarsPanel: copy } },
    interpolation: { escapeValue: false },
});

const NOW = Date.parse('2026-12-04T12:00:00Z');

function webinar(over: Partial<WebinarDto> & Pick<WebinarDto, 'id' | 'startsAt'>): WebinarDto {
    return {
        title: over.id,
        description: null,
        endsAt: new Date(Date.parse(over.startsAt) + 60 * 60 * 1000).toISOString(),
        joinUrl: null,
        recordingUrl: null,
        active: true,
        ...over,
    };
}

const ROWS: WebinarDto[] = [
    webinar({
        id: 'Running now',
        startsAt: '2026-12-04T11:30:00Z',
        joinUrl: 'https://meet.example.com/live',
    }),
    webinar({
        id: 'Starting soon',
        startsAt: '2026-12-04T12:20:00Z',
        joinUrl: 'https://meet.example.com/soon',
    }),
    webinar({ id: 'Next week', startsAt: '2026-12-11T11:30:00Z' }),
    webinar({ id: 'Bad link', startsAt: '2026-12-18T11:30:00Z', joinUrl: 'javascript:alert(1)' }),
    webinar({
        id: 'Last Friday',
        startsAt: '2026-11-27T11:30:00Z',
        recordingUrl: 'https://cdn.example.com/rec.mp4',
    }),
    webinar({ id: 'Two Fridays ago', startsAt: '2026-11-20T11:30:00Z' }),
];

function renderPanel(webinars: WebinarDto[] | undefined = ROWS) {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    return render(
        <QueryClientProvider client={client}>
            <I18nextProvider i18n={i18n}>
                <WebinarsPanel
                    open
                    onClose={() => {}}
                    webinars={webinars}
                    loading={false}
                    error={false}
                    onRetry={() => {}}
                    now={NOW}
                />
            </I18nextProvider>
        </QueryClientProvider>
    );
}

afterEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
});

describe('webinarPhase', () => {
    const w = { startsAt: '2026-12-04T11:30:00Z', endsAt: '2026-12-04T12:30:00Z' };
    it('is live from the start up to the end', () => {
        expect(webinarPhase(w, Date.parse(w.startsAt) - 1)).toBe('upcoming');
        expect(webinarPhase(w, Date.parse(w.startsAt))).toBe('live');
        expect(webinarPhase(w, Date.parse(w.endsAt) - 1)).toBe('live');
        expect(webinarPhase(w, Date.parse(w.endsAt))).toBe('past');
    });
});

describe('safeLink', () => {
    it('only lets http(s) links through', () => {
        expect(safeLink('https://meet.example.com/x')).toBe('https://meet.example.com/x');
        expect(safeLink('javascript:alert(1)')).toBeNull();
        expect(safeLink('meet.example.com/x')).toBeNull();
        expect(safeLink(null)).toBeNull();
    });
});

describe('webinarRailState (the dock button)', () => {
    const past = webinar({ id: 'past', startsAt: '2026-11-27T11:30:00Z' });
    const live = webinar({ id: 'live', startsAt: '2026-12-04T11:30:00Z' });
    const next = webinar({ id: 'next', startsAt: '2026-12-11T11:30:00Z' });
    const later = webinar({ id: 'later', startsAt: '2026-12-18T11:30:00Z' });

    it('shows LIVE while one runs, even with others coming up', () => {
        expect(webinarRailState([past, live, next], NOW)).toEqual({ state: 'live' });
    });

    it('counts down to the soonest upcoming webinar', () => {
        expect(webinarRailState([later, past, next], NOW)).toEqual({ state: 'upcoming', next });
    });

    it('shows nothing with only past webinars, none, or no data yet', () => {
        expect(webinarRailState([past], NOW).state).toBe('none');
        expect(webinarRailState([], NOW).state).toBe('none');
        expect(webinarRailState(undefined, NOW).state).toBe('none');
    });

    it('stays upcoming until the start, then flips to LIVE, then clears', () => {
        const start = Date.parse(next.startsAt);
        expect(webinarRailState([next], start - 1).state).toBe('upcoming');
        expect(webinarRailState([next], start).state).toBe('live');
        expect(webinarRailState([next], Date.parse(next.endsAt)).state).toBe('none');
    });
});

describe('countdownParts (the rail countdown)', () => {
    const MIN = 60 * 1000;
    const HOUR = 60 * MIN;
    const DAY = 24 * HOUR;

    it('shows days and hours while a day or more is left', () => {
        expect(countdownParts(6 * DAY + 23 * HOUR + 30 * MIN)).toEqual({
            unit: 'days',
            d: 6,
            h: 23,
            m: 30,
        });
    });

    it('shows hours and minutes inside the last day', () => {
        expect(countdownParts(3 * HOUR + 20 * MIN)).toMatchObject({ unit: 'hours', h: 3, m: 20 });
    });

    it('shows minutes inside the last hour, rounding up so it never reads 0m', () => {
        expect(countdownParts(20 * MIN)).toMatchObject({ unit: 'minutes', m: 20 });
        expect(countdownParts(19 * MIN + 1000)).toMatchObject({ unit: 'minutes', m: 20 });
        expect(countdownParts(5000)).toMatchObject({ unit: 'minutes', m: 1 });
        expect(countdownParts(-1000)).toMatchObject({ unit: 'minutes', m: 1 });
    });

    it('rolls 59m 30s up to a full hour', () => {
        expect(countdownParts(59 * MIN + 30 * 1000)).toMatchObject({ unit: 'hours', h: 1, m: 0 });
    });
});

describe('WebinarsPanel', () => {
    it('shows the live webinar with a Join now button that opens its link', () => {
        const open = vi.spyOn(window, 'open').mockReturnValue(null);
        renderPanel();
        expect(screen.getByText('Live now')).toBeTruthy();
        fireEvent.click(screen.getByRole('button', { name: /join now/i }));
        expect(open).toHaveBeenCalledWith(
            'https://meet.example.com/live',
            '_blank',
            'noopener,noreferrer'
        );
    });

    it('lists upcoming webinars soonest first, with a Join button or "link coming soon"', () => {
        renderPanel();
        expect(screen.getByText('Starts in 20 min')).toBeTruthy();
        expect(screen.getAllByRole('button', { name: /^join$/i })).toHaveLength(1);
        // No link yet, and a javascript: link, both read as "coming soon" — never a button.
        expect(screen.getAllByText('Join link coming soon')).toHaveLength(2);
        const titles = screen
            .getAllByText(/Starting soon|Next week|Bad link/)
            .map((n) => n.textContent);
        expect(titles).toEqual(['Starting soon', 'Next week', 'Bad link']);
    });

    it('plays a past recording in the app, and marks the ones without a recording', () => {
        renderPanel();
        expect(screen.getByText(/Recording coming soon/)).toBeTruthy();
        expect(
            (screen.getByRole('button', { name: /Two Fridays ago/ }) as HTMLButtonElement).disabled
        ).toBe(true);
        fireEvent.click(screen.getByRole('button', { name: /Last Friday/ }));
        const video = document.querySelector('video');
        expect(video?.getAttribute('src')).toBe('https://cdn.example.com/rec.mp4');
    });

    it('shows the loading state while Retry refetches after an error', () => {
        const retry = vi.fn();
        const { rerender } = render(
            <I18nextProvider i18n={i18n}>
                <WebinarsPanel
                    open
                    onClose={() => {}}
                    webinars={undefined}
                    loading={false}
                    error
                    onRetry={retry}
                    now={NOW}
                />
            </I18nextProvider>
        );
        fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
        expect(retry).toHaveBeenCalledTimes(1);
        rerender(
            <I18nextProvider i18n={i18n}>
                <WebinarsPanel
                    open
                    onClose={() => {}}
                    webinars={undefined}
                    loading
                    error
                    onRetry={retry}
                    now={NOW}
                />
            </I18nextProvider>
        );
        expect(screen.queryByText("Couldn't load webinars.")).toBeNull();
    });

    it('says so when there are no webinars yet', () => {
        renderPanel([]);
        expect(screen.getByText('No webinars yet')).toBeTruthy();
    });
});

describe('useWebinarClock', () => {
    it('catches up when the list arrives late, then flips to past at the end', () => {
        vi.useFakeTimers();
        vi.setSystemTime(Date.parse('2026-12-04T10:00:00Z'));
        // Props spelled out: inferred from initialProps alone, `rows` would be typed as undefined.
        const { result, rerender } = renderHook<number, { rows: WebinarDto[] | undefined }>(
            ({ rows }) => useWebinarClock(rows),
            { initialProps: { rows: undefined } }
        );
        // Nothing ahead: no timer keeps the dock re-rendering.
        expect(vi.getTimerCount()).toBe(0);

        // Time passes with no timer running, then the list arrives mid-webinar.
        vi.setSystemTime(Date.parse('2026-12-04T11:40:00Z'));
        const rows = [webinar({ id: 'w', startsAt: '2026-12-04T11:30:00Z' })];
        act(() => rerender({ rows }));
        expect(webinarPhase(rows[0]!, result.current)).toBe('live');

        act(() => vi.advanceTimersByTime(51 * 60 * 1000));
        expect(webinarPhase(rows[0]!, result.current)).toBe('past');
        expect(vi.getTimerCount()).toBe(0);
    });

    it('flips an upcoming webinar to live at its start time', () => {
        vi.useFakeTimers();
        vi.setSystemTime(Date.parse('2026-12-04T09:00:00Z'));
        const rows = [webinar({ id: 'w', startsAt: '2026-12-04T11:30:00Z' })];
        const { result } = renderHook(() => useWebinarClock(rows));
        expect(webinarPhase(rows[0]!, result.current)).toBe('upcoming');
        act(() => vi.advanceTimersByTime(2.5 * 60 * 60 * 1000 + 2000));
        expect(webinarPhase(rows[0]!, result.current)).toBe('live');
    });
});

describe('one-click join (admins of every institute)', () => {
    const live = webinar({
        id: 'Running now',
        startsAt: '2026-12-04T11:30:00Z',
        liveScheduleId: 'sched-1',
    });

    function fakeTab() {
        return { opener: {} as unknown, location: { href: '' }, close: vi.fn() };
    }

    it('opens the live class in the tab it opened inside the click', async () => {
        const tab = fakeTab();
        const open = vi.spyOn(window, 'open').mockReturnValue(tab as unknown as Window);
        vi.mocked(authenticatedAxiosInstance.get).mockResolvedValue({
            data: { joinUrl: 'https://bbb.example.com/join?name=A' },
        });
        renderPanel([live]);
        fireEvent.click(screen.getByRole('button', { name: /join now/i }));
        // The blank tab is opened synchronously, before the request, so it is never popup-blocked.
        expect(open).toHaveBeenCalledWith('', '_blank');
        await waitFor(() => expect(tab.location.href).toBe('https://bbb.example.com/join?name=A'));
        expect(tab.opener).toBeNull();
        expect(authenticatedAxiosInstance.get).toHaveBeenCalledWith(
            'https://api.example/admin-core-service/live-sessions/provider/meeting/join',
            { params: { scheduleId: 'sched-1', role: 'VIEWER' } }
        );
    });

    it('closes the tab and says so when the class has not started yet', async () => {
        const tab = fakeTab();
        vi.spyOn(window, 'open').mockReturnValue(tab as unknown as Window);
        vi.mocked(authenticatedAxiosInstance.get).mockResolvedValue({
            data: { status: 'NOT_STARTED' },
        });
        renderPanel([live]);
        fireEvent.click(screen.getByRole('button', { name: /join now/i }));
        await waitFor(() => expect(tab.close).toHaveBeenCalled());
        expect(toast.info).toHaveBeenCalledWith(copy.notStarted);
    });

    it('closes the tab and reports a failed join', async () => {
        const tab = fakeTab();
        vi.spyOn(window, 'open').mockReturnValue(tab as unknown as Window);
        vi.mocked(authenticatedAxiosInstance.get).mockRejectedValue(new Error('network'));
        renderPanel([live]);
        fireEvent.click(screen.getByRole('button', { name: /join now/i }));
        await waitFor(() => expect(toast.error).toHaveBeenCalledWith(copy.joinFailed));
        expect(tab.close).toHaveBeenCalled();
    });
});

describe('webinar details dialog', () => {
    const REGISTRATION = 'https://learner.example/register/live-class?sessionId=sess-2';

    beforeEach(() => {
        vi.mocked(axios.get).mockReset();
        vi.mocked(getOrCreateShortLink).mockReset();
        vi.mocked(copyTextToClipboard).mockReset();
        vi.mocked(toast.success).mockReset();
    });

    function fakeTab() {
        return { opener: {} as unknown, location: { href: '' }, close: vi.fn() };
    }

    function coverApi() {
        vi.mocked(axios.get).mockImplementation(async (url: string) =>
            url.includes('get-session-by-schedule-id')
                ? {
                      data: {
                          coverFileId: 'cover-1',
                          registrationFormLinkForPublicSessions: REGISTRATION,
                      },
                  }
                : { data: 'https://cdn.example.com/cover.png' }
        );
    }

    it('shows the countdown and the class cover, and joins from there', async () => {
        // Only Date is faked: the dialog's one-second tick keeps running on real timers.
        vi.useFakeTimers({ toFake: ['Date'] });
        vi.setSystemTime(NOW);
        coverApi();
        const tab = fakeTab();
        vi.spyOn(window, 'open').mockReturnValue(tab as unknown as Window);
        vi.mocked(authenticatedAxiosInstance.get).mockResolvedValue({
            data: { joinUrl: 'https://bbb.example.com/join?name=A' },
        });
        renderPanel([
            webinar({
                id: 'Starting soon',
                startsAt: '2026-12-04T12:20:00Z',
                liveScheduleId: 'sched-2',
            }),
        ]);

        fireEvent.click(screen.getByRole('button', { name: 'Open details for Starting soon' }));
        const dialog = await screen.findByRole('dialog');
        expect(within(dialog).getByText('Starts in')).toBeTruthy();
        expect(within(dialog).getByRole('timer').textContent).toBe('00Hours20Mins00Secs');

        await waitFor(() =>
            expect(
                within(dialog).getByRole('img', { name: 'Starting soon' }).getAttribute('src')
            ).toBe('https://cdn.example.com/cover.png')
        );
        expect(axios.get).toHaveBeenCalledWith(
            'https://api.example/admin-core-service/live-session/guest/get-session-by-schedule-id',
            { params: { scheduleId: 'sched-2' } }
        );
        expect(axios.get).toHaveBeenCalledWith(
            'https://api.example/media-service/public/get-public-url',
            { params: { fileId: 'cover-1', expiryDays: 1 } }
        );

        fireEvent.click(within(dialog).getByRole('button', { name: /^join$/i }));
        await waitFor(() => expect(tab.location.href).toBe('https://bbb.example.com/join?name=A'));
        expect(authenticatedAxiosInstance.get).toHaveBeenCalledWith(
            'https://api.example/admin-core-service/live-sessions/provider/meeting/join',
            { params: { scheduleId: 'sched-2', role: 'VIEWER' } }
        );
    });

    it('shows Live now with a Join now button once the webinar has started', async () => {
        vi.useFakeTimers({ toFake: ['Date'] });
        vi.setSystemTime(NOW);
        coverApi();
        renderPanel([
            webinar({
                id: 'Running now',
                startsAt: '2026-12-04T11:30:00Z',
                liveScheduleId: 'sched-1',
            }),
        ]);
        fireEvent.click(screen.getByRole('button', { name: 'Open details for Running now' }));
        const dialog = await screen.findByRole('dialog');
        expect(within(dialog).getByText('Live now')).toBeTruthy();
        expect(within(dialog).queryByRole('timer')).toBeNull();
        expect(within(dialog).getByRole('button', { name: /join now/i })).toBeTruthy();
    });

    it('skips the cover lookup when there is no live class, and says the link is coming', async () => {
        vi.useFakeTimers({ toFake: ['Date'] });
        vi.setSystemTime(NOW);
        renderPanel([webinar({ id: 'Next week', startsAt: '2026-12-11T11:30:00Z' })]);
        fireEvent.click(screen.getByRole('button', { name: 'Open details for Next week' }));
        const dialog = await screen.findByRole('dialog');
        expect(within(dialog).getByRole('timer').textContent).toBe(
            '6Days23Hours30Mins00Secs'
        );
        expect(within(dialog).queryByRole('img')).toBeNull();
        expect(within(dialog).getByText('Join link coming soon')).toBeTruthy();
        expect(axios.get).not.toHaveBeenCalled();
        // Nothing to invite anyone to yet.
        expect(within(dialog).queryByText('Invite your team')).toBeNull();
    });

    it('copies the short invite link of the class registration page', async () => {
        vi.useFakeTimers({ toFake: ['Date'] });
        vi.setSystemTime(NOW);
        coverApi();
        vi.mocked(getOrCreateShortLink).mockResolvedValue({
            absoluteUrl: 'https://u.example/s/abc123',
        } as Awaited<ReturnType<typeof getOrCreateShortLink>>);
        vi.mocked(copyTextToClipboard).mockResolvedValue(true);
        renderPanel([
            webinar({
                id: 'Starting soon',
                startsAt: '2026-12-04T12:20:00Z',
                liveScheduleId: 'sched-2',
            }),
        ]);
        fireEvent.click(screen.getByRole('button', { name: 'Open details for Starting soon' }));
        const dialog = await screen.findByRole('dialog');
        fireEvent.click(await within(dialog).findByRole('button', { name: /copy invite link/i }));

        await waitFor(() =>
            expect(copyTextToClipboard).toHaveBeenCalledWith('https://u.example/s/abc123')
        );
        // Keyed on the class, so a webinar moved to another class never reuses a stale code.
        expect(getOrCreateShortLink).toHaveBeenCalledWith({
            source: 'WEBINAR_INVITE',
            sourceId: 'sched-2',
            destinationUrl: REGISTRATION,
            shortCode: 'hint-sched-2',
        });
        expect(toast.success).toHaveBeenCalledWith('Invite link copied: u.example/s/abc123');
    });

    it('shares the invite on WhatsApp through the tab opened inside the click', async () => {
        vi.useFakeTimers({ toFake: ['Date'] });
        vi.setSystemTime(NOW);
        coverApi();
        // The shortener is down: the full registration link goes out instead.
        vi.mocked(getOrCreateShortLink).mockRejectedValue(new Error('down'));
        const tab = fakeTab();
        const open = vi.spyOn(window, 'open').mockReturnValue(tab as unknown as Window);
        renderPanel([
            webinar({
                id: 'Starting soon',
                startsAt: '2026-12-04T12:20:00Z',
                liveScheduleId: 'sched-2',
            }),
        ]);
        fireEvent.click(screen.getByRole('button', { name: 'Open details for Starting soon' }));
        const dialog = await screen.findByRole('dialog');
        fireEvent.click(
            await within(dialog).findByRole('button', { name: /share on whatsapp/i })
        );

        expect(open).toHaveBeenCalledWith('', '_blank');
        await waitFor(() => expect(tab.location.href).toMatch(/^https:\/\/wa\.me\/\?text=/));
        const text = decodeURIComponent(tab.location.href.split('text=')[1]!);
        expect(text).toContain('"Starting soon"');
        expect(text).toContain(`Register here: ${REGISTRATION}`);
        expect(tab.opener).toBeNull();
    });

    it('shares a plain join link as it is when the webinar has no class', async () => {
        vi.useFakeTimers({ toFake: ['Date'] });
        vi.setSystemTime(NOW);
        vi.mocked(copyTextToClipboard).mockResolvedValue(true);
        renderPanel([
            webinar({
                id: 'Starting soon',
                startsAt: '2026-12-04T12:20:00Z',
                joinUrl: 'https://meet.example.com/soon',
            }),
        ]);
        fireEvent.click(screen.getByRole('button', { name: 'Open details for Starting soon' }));
        const dialog = await screen.findByRole('dialog');
        fireEvent.click(within(dialog).getByRole('button', { name: /copy invite link/i }));
        await waitFor(() =>
            expect(copyTextToClipboard).toHaveBeenCalledWith('https://meet.example.com/soon')
        );
        expect(getOrCreateShortLink).not.toHaveBeenCalled();
        expect(toast.success).toHaveBeenCalledWith('Invite link copied');
    });
});
