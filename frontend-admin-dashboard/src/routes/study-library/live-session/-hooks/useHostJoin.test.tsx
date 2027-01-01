/**
 * "Start as Host" is the one button that must not be wrong at class time, so
 * this pins down the two things that decide what it does: which provider gets
 * which endpoint, and when the button is offered at all.
 *
 * The time gate matters because on BBB and Zoom starting really does create the
 * meeting room — an ungated button on a three-weeks-out class is a footgun.
 */
import { describe, expect, it, vi, beforeEach, type Mock } from 'vitest';
import { renderHook } from '@testing-library/react';

const navigate = vi.fn();
vi.mock('@tanstack/react-router', () => ({ useNavigate: () => navigate }));
// Called both as axios.get(url, config) and as axios({ url, params }); both go through `get`.
vi.mock('@/lib/auth/axiosInstance', () => {
    const get = vi.fn();
    const call = (config: { url: string; params?: unknown }) =>
        get(config.url, { params: config.params });
    return { default: Object.assign(call, { get, post: vi.fn() }) };
});
vi.mock('sonner', () => ({ toast: { error: vi.fn(), info: vi.fn(), success: vi.fn() } }));
// The app's in-app class (VacademyMeet). False by default = web / builds without the plugin.
const { openInAppMeeting } = vi.hoisted(() => ({ openInAppMeeting: vi.fn() }));
vi.mock('@/native/vacademyMeet', () => ({ openInAppMeeting }));
// Web by default; the in-app class screen only exists in the native app builds.
const { isNativeMock } = vi.hoisted(() => ({ isNativeMock: vi.fn(() => false) }));
vi.mock('@/native/platform', async (importOriginal) => ({
    ...(await importOriginal<typeof import('@/native/platform')>()),
    isNative: isNativeMock,
}));

import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { toast } from 'sonner';
import { useHostJoin } from './useHostJoin';
import {
    classStartInstant,
    isHostWindowOpen,
    isTooEarlyToHost,
    DEFAULT_HOST_LEAD_MINUTES,
} from '../-utils/live-sesstions';
import { CLASS_ENDED_EVENT, type ClassEnded } from '@/components/live-class-popup/class-ended';
import { CLASS_POPUP_BLOCKED_EVENT } from '@/components/live-class-popup/class-popup-blocked';

const get = authenticatedAxiosInstance.get as unknown as Mock;
const post = authenticatedAxiosInstance.post as unknown as Mock;
const openSpy = vi.fn();

const base = { sessionId: 'sess-1', scheduleId: 'sched-1' };
const resolver = () => renderHook(() => useHostJoin()).result.current.resolveHostAction;

/** The blank tab startMeet opens inside the click, then points at Meet. */
const fakeTab = () => ({
    opener: {} as unknown,
    closed: false,
    close: vi.fn(),
    location: { href: '' },
    document: { title: '', body: { textContent: '' } },
});

beforeEach(() => {
    vi.clearAllMocks();
    vi.stubGlobal('open', openSpy);
    openInAppMeeting.mockResolvedValue(false);
    isNativeMock.mockReturnValue(false);
});

describe('useHostJoin — provider routing', () => {
    it('sends BBB to the moderator join endpoint, in the tab opened on click', async () => {
        const tab = fakeTab();
        openSpy.mockReturnValueOnce(tab);
        get.mockResolvedValue({ data: { joinUrl: 'https://bbb.example.com/join?x=1' } });
        const action = resolver()({ ...base, linkType: 'bbb' });

        expect(action?.kind).toBe('host');
        await action?.run();

        expect(get).toHaveBeenCalledWith(
            expect.stringContaining('/provider/meeting/join'),
            { params: { scheduleId: 'sched-1', role: 'MODERATOR', recreate: false } }
        );
        // The tab is opened inside the click, before the request, so the pop-up blocker allows it.
        expect(openSpy).toHaveBeenCalledTimes(1);
        expect(openSpy).toHaveBeenCalledWith('', '_blank');
        expect(tab.opener).toBeNull();
        expect(tab.location.href).toBe('https://bbb.example.com/join?x=1');
    });

    it('offers the BBB link from a fresh click when the browser blocks the tab', async () => {
        get.mockResolvedValue({ data: { joinUrl: 'https://bbb.example.com/join?x=1' } });
        const seen: string[] = [];
        const onBlocked = (e: Event) => seen.push((e as CustomEvent<{ url: string }>).detail.url);
        window.addEventListener(CLASS_POPUP_BLOCKED_EVENT, onBlocked);

        await resolver()({ ...base, linkType: 'bbb' })?.run();
        window.removeEventListener(CLASS_POPUP_BLOCKED_EVENT, onBlocked);

        expect(openSpy).toHaveBeenNthCalledWith(1, '', '_blank');
        expect(openSpy).toHaveBeenNthCalledWith(2, 'https://bbb.example.com/join?x=1', '_blank');
        expect(seen).toEqual(['https://bbb.example.com/join?x=1']);
        expect(toast.error).not.toHaveBeenCalled();
    });

    it('closes the blank tab when the room has ended, asks in the page, and starts again from that click', async () => {
        const first = fakeTab();
        const second = fakeTab();
        openSpy.mockReturnValueOnce(first).mockReturnValueOnce(second);
        const confirm = vi.fn(() => true);
        vi.stubGlobal('confirm', confirm);
        get.mockResolvedValueOnce({ data: { status: 'MEETING_ENDED' } });
        const asked: ClassEnded[] = [];
        const onEnded = (e: Event) => asked.push((e as CustomEvent<ClassEnded>).detail);
        window.addEventListener(CLASS_ENDED_EVENT, onEnded);

        await resolver()({ ...base, linkType: 'bbb' })?.run();
        window.removeEventListener(CLASS_ENDED_EVENT, onEnded);

        // window.confirm froze the page behind the blank tab, so the question was never seen.
        expect(confirm).not.toHaveBeenCalled();
        expect(first.close).toHaveBeenCalled();
        expect(get).toHaveBeenCalledTimes(1);
        expect(asked).toHaveLength(1);

        get.mockResolvedValueOnce({ data: { joinUrl: 'https://bbb.example.com/join?x=2' } });
        asked[0]?.startAgain();
        expect(openSpy).toHaveBeenCalledTimes(2);
        await vi.waitFor(() =>
            expect(second.location.href).toBe('https://bbb.example.com/join?x=2')
        );
        expect(get).toHaveBeenLastCalledWith(expect.stringContaining('/provider/meeting/join'), {
            params: { scheduleId: 'sched-1', role: 'MODERATOR', recreate: true },
        });
    });

    it('closes the BBB tab opened on click when the join call fails', async () => {
        const tab = fakeTab();
        openSpy.mockReturnValueOnce(tab);
        get.mockRejectedValue(new Error('boom'));

        await resolver()({ ...base, linkType: 'bbb' })?.run();

        expect(tab.close).toHaveBeenCalled();
        expect(toast.error).toHaveBeenCalled();
    });

    it('opens BBB in the app\'s own class screen when the app has one, not in the browser', async () => {
        isNativeMock.mockReturnValue(true);
        get.mockResolvedValue({ data: { joinUrl: 'https://bbb.example.com/join?x=1' } });
        openInAppMeeting.mockResolvedValue(true);

        await resolver()({ ...base, linkType: 'bbb' })?.run();

        expect(openInAppMeeting).toHaveBeenCalledWith('https://bbb.example.com/join?x=1');
        expect(openSpy).not.toHaveBeenCalled();
        expect(toast.error).not.toHaveBeenCalled();
    });

    it('sends Zoom to the in-app host route, never an external URL', async () => {
        const action = resolver()({ ...base, linkType: 'zoom' });

        expect(action?.kind).toBe('host');
        await action?.run();

        expect(navigate).toHaveBeenCalledWith({
            to: '/study-library/live-session/host/$scheduleId',
            params: { scheduleId: 'sched-1' },
            search: { sessionId: 'sess-1' },
        });
        expect(get).not.toHaveBeenCalled();
        expect(openSpy).not.toHaveBeenCalled();
    });

    describe('a class with a Zoom link', () => {
        const link = 'https://us02web.zoom.us/j/123?pwd=abc';
        const zoom = { ...base, linkType: 'zoom', meetingLink: link };

        it('opens the pasted link in the tab opened on click, and hosts nothing here', async () => {
            const tab = fakeTab();
            openSpy.mockReturnValueOnce(tab);
            get.mockResolvedValue({ data: { providerMeetingId: null, customMeetingLink: link } });

            const action = resolver()(zoom);
            expect(action?.kind).toBe('host');
            await action?.run();

            expect(openSpy).toHaveBeenCalledTimes(1);
            expect(openSpy).toHaveBeenCalledWith('', '_blank');
            expect(tab.opener).toBeNull();
            expect(tab.location.href).toBe(link);
            expect(navigate).not.toHaveBeenCalled();
        });

        it("prefers this date's own link over the one on the card", async () => {
            const tab = fakeTab();
            openSpy.mockReturnValueOnce(tab);
            get.mockResolvedValue({ data: { customMeetingLink: 'https://zoom.us/j/999' } });

            await resolver()(zoom)?.run();

            expect(tab.location.href).toBe('https://zoom.us/j/999');
        });

        it('still hosts in the app when Vacademy created the meeting', async () => {
            const tab = fakeTab();
            openSpy.mockReturnValueOnce(tab);
            get.mockResolvedValue({ data: { providerMeetingId: '987', customMeetingLink: link } });

            await resolver()(zoom)?.run();

            expect(tab.close).toHaveBeenCalled();
            expect(tab.location.href).toBe('');
            expect(navigate).toHaveBeenCalledTimes(1);
        });

        it('keeps the in-app page for a meeting that is still being set up', async () => {
            const tab = fakeTab();
            openSpy.mockReturnValueOnce(tab);
            get.mockResolvedValue({ data: { providerMeetingId: null, customMeetingLink: null } });

            await resolver()(zoom)?.run();

            expect(tab.location.href).toBe('');
            expect(navigate).toHaveBeenCalledTimes(1);
        });

        it('does not take the class material link for the Zoom link', async () => {
            await resolver()({
                ...base,
                linkType: 'zoom',
                defaultClassLink: 'https://example.com/notes',
            })?.run();

            expect(openSpy).not.toHaveBeenCalled();
            expect(navigate).toHaveBeenCalledTimes(1);
        });

        it('opens the link it already has when the details cannot be read', async () => {
            const tab = fakeTab();
            openSpy.mockReturnValueOnce(tab);
            get.mockRejectedValue(new Error('boom'));

            await resolver()(zoom)?.run();

            expect(tab.location.href).toBe(link);
            expect(toast.error).not.toHaveBeenCalled();
        });

        it('offers the link from a fresh click when pop-ups are blocked', async () => {
            const blocked = vi.fn();
            window.addEventListener(CLASS_POPUP_BLOCKED_EVENT, blocked);
            openSpy.mockReturnValue(null);
            get.mockResolvedValue({ data: { customMeetingLink: link } });

            await resolver()(zoom)?.run();

            expect(blocked).toHaveBeenCalledTimes(1);
            window.removeEventListener(CLASS_POPUP_BLOCKED_EVENT, blocked);
            openSpy.mockReset();
        });

        it('opens the link outside the app in the native build', async () => {
            isNativeMock.mockReturnValue(true);
            get.mockResolvedValue({ data: { customMeetingLink: link } });

            await resolver()(zoom)?.run();

            expect(openSpy).toHaveBeenCalledTimes(1);
            expect(openSpy).toHaveBeenCalledWith(link, '_blank', 'noopener,noreferrer');
            expect(navigate).not.toHaveBeenCalled();
        });
    });

    it('opens Meet at once in the tab opened on click when already a co-host', async () => {
        const tab = fakeTab();
        openSpy.mockReturnValueOnce(tab);
        get.mockResolvedValue({
            data: { joinUrl: 'https://meet.google.com/abc-defg-hij', cohostEmail: 'person23@example.com' },
        });

        await resolver()({ ...base, linkType: 'google meet' })?.run();

        expect(openSpy).toHaveBeenCalledTimes(1);
        expect(openSpy).toHaveBeenCalledWith('', '_blank');
        expect(tab.opener).toBeNull();
        expect(tab.location.href).toBe('https://meet.google.com/abc-defg-hij');
    });

    it('waits before opening Meet when the co-host was only just added', async () => {
        vi.useFakeTimers();
        const tab = fakeTab();
        openSpy.mockReturnValueOnce(tab);
        get.mockResolvedValue({
            data: {
                joinUrl: 'https://meet.google.com/abc-defg-hij',
                cohostEmail: 'person23@example.com',
                cohostJustAdded: true,
            },
        });

        const run = resolver()({ ...base, linkType: 'google meet' })?.run();
        await vi.advanceTimersByTimeAsync(4000);
        expect(tab.location.href).toBe('');
        await vi.advanceTimersByTimeAsync(1000);
        await run;
        expect(tab.location.href).toBe('https://meet.google.com/abc-defg-hij');
        vi.useRealTimers();
    });

    it('closes the pending Meet tab when the join call fails', async () => {
        const tab = fakeTab();
        openSpy.mockReturnValueOnce(tab);
        get.mockRejectedValue(new Error('boom'));

        await resolver()({ ...base, linkType: 'google meet' })?.run();

        expect(tab.close).toHaveBeenCalled();
        expect(toast.error).toHaveBeenCalled();
    });

    it('tells the layout when the Meet tab is closed, so the tutor feedback form can open', async () => {
        vi.useFakeTimers();
        const heard: string[] = [];
        const onEnded = (e: Event) => heard.push((e as CustomEvent).detail.scheduleId);
        window.addEventListener('vacademy:hosted-class-ended', onEnded);
        try {
            const tab = fakeTab();
            openSpy.mockReturnValueOnce(tab);
            get.mockResolvedValue({ data: { joinUrl: 'https://meet.google.com/abc-defg-hij' } });
            await resolver()({ ...base, linkType: 'google meet' })?.run();

            vi.advanceTimersByTime(6_000);
            expect(heard).toEqual([]);
            tab.closed = true;
            vi.advanceTimersByTime(6_000);
            expect(heard).toEqual(['sched-1']);
        } finally {
            window.removeEventListener('vacademy:hosted-class-ended', onEnded);
            vi.useRealTimers();
        }
    });

    it('sends Google Meet to the meet-join endpoint', async () => {
        get.mockResolvedValue({ data: { joinUrl: 'https://meet.google.com/abc-defg-hij' } });
        await resolver()({ ...base, linkType: 'google meet' })?.run();

        expect(get).toHaveBeenCalledWith(
            expect.stringContaining('/provider/meeting/google-meet-join'),
            { params: { scheduleId: 'sched-1' } }
        );
    });

    it('sends Zoho to session-links and opens the pre-signed host URL', async () => {
        get.mockResolvedValue({
            data: { hostUrl: 'https://meeting.zoho.com/start/xyz', joinUrl: 'https://z/join' },
        });
        const action = resolver()({ ...base, linkType: 'zoho' });

        expect(action?.kind).toBe('host');
        await action?.run();

        expect(get).toHaveBeenCalledWith(
            expect.stringContaining('/provider/meeting/session-links'),
            { params: { scheduleId: 'sched-1' } }
        );
        // Opened as a watched tab (not noopener): closing it opens the tutor feedback form.
        expect(openSpy).toHaveBeenCalledWith('https://meeting.zoho.com/start/xyz', '_blank');
    });

    it('accepts the enum-style link types the backend also emits', () => {
        expect(resolver()({ ...base, linkType: 'BBB_MEETING' })?.kind).toBe('host');
        expect(resolver()({ ...base, linkType: 'ZOOM_MEETING' })?.kind).toBe('host');
        expect(resolver()({ ...base, linkType: 'GOOGLE_MEET' })?.kind).toBe('host');
        expect(resolver()({ ...base, linkType: 'ZOHO_MEETING' })?.kind).toBe('host');
    });
});

describe('useHostJoin — Zoho degradation', () => {
    it('falls back to the class link when the occurrence has no host URL', async () => {
        get.mockResolvedValue({ data: {} });
        await resolver()({
            ...base,
            linkType: 'zoho',
            meetingLink: 'https://meeting.zoho.com/join/fallback',
        })?.run();

        expect(openSpy).toHaveBeenCalledWith(
            'https://meeting.zoho.com/join/fallback',
            '_blank',
            'noopener,noreferrer'
        );
        expect(toast.info).toHaveBeenCalled();
    });

    it('falls back to the class link when session-links itself fails', async () => {
        get.mockRejectedValue(new Error('boom'));
        await resolver()({
            ...base,
            linkType: 'zoho',
            meetingLink: 'https://meeting.zoho.com/join/fallback',
        })?.run();

        expect(openSpy).toHaveBeenCalledWith(
            'https://meeting.zoho.com/join/fallback',
            '_blank',
            'noopener,noreferrer'
        );
    });

    it('never opens a blank tab when there is no link at all', async () => {
        get.mockResolvedValue({ data: {} });
        await resolver()({ ...base, linkType: 'zoho' })?.run();

        expect(openSpy).not.toHaveBeenCalled();
        expect(toast.error).toHaveBeenCalled();
    });
});

describe('useHostJoin — external links', () => {
    it('offers YouTube and other custom links as a plain external open', () => {
        const action = resolver()({
            ...base,
            linkType: 'youtube',
            meetingLink: 'https://youtube.com/live/abc',
        });

        expect(action?.kind).toBe('external');
        action?.run();
        expect(openSpy).toHaveBeenCalledWith(
            'https://youtube.com/live/abc',
            '_blank',
            'noopener,noreferrer'
        );
    });

    it('uses the day-level default class link when there is no meeting link', () => {
        const action = resolver()({
            ...base,
            linkType: 'other',
            defaultClassLink: 'https://example.com/class',
        });

        expect(action?.kind).toBe('external');
    });

    it('returns null when a session has nothing to open', () => {
        expect(resolver()({ ...base, linkType: 'other' })).toBeNull();
    });

    it('refuses a non-http link rather than opening it', () => {
        // eslint-disable-next-line no-script-url
        const action = resolver()({
            ...base,
            linkType: 'other',
            meetingLink: 'javascript:alert(1)',
        });
        expect(action).toBeNull();
    });
});

describe('an AI class', () => {
    const aiClass = { ...base, linkType: 'ai_class', meetingLink: 'https://example.com/a' };

    it('offers staff to run it, never its link, and nothing without a class date', () => {
        expect(resolver()(aiClass)?.kind).toBe('assist');
        expect(resolver()({ ...aiClass, scheduleId: '' })).toBeNull();
    });

    it('opens the page the server names on the learner portal, in a new tab', async () => {
        const tab = fakeTab();
        openSpy.mockReturnValue(tab);
        post.mockResolvedValue({ data: { path: '/ai-class-assist?c=sched-1#t=abc' } });

        await resolver()(aiClass)?.run();

        expect(post).toHaveBeenCalledWith(
            expect.stringMatching(/\/tutor-class\/v1\/classes\/sched-1\/assist-ticket$/)
        );
        expect(tab.opener).toBeNull();
        expect(tab.location.href).toMatch(/^https:\/\/.+\/ai-class-assist\?c=sched-1#t=abc$/);
    });

    it('says why in the server words when this person may not run it', async () => {
        const tab = fakeTab();
        openSpy.mockReturnValue(tab);
        const sentence = 'This class has its own assistants, and you are not one of them.';
        post.mockRejectedValue({
            response: {
                status: 403,
                data: { detail: { reason: 'not_assigned', message: sentence } },
            },
        });

        await resolver()(aiClass)?.run();

        expect(tab.close).toHaveBeenCalled();
        expect(toast.error).toHaveBeenCalledWith(sentence);
    });
});

describe('isHostWindowOpen', () => {
    const start = new Date('2026-03-09T11:00:00Z');
    const end = new Date('2026-03-09T12:15:00Z');

    it('is open while the class is running', () => {
        expect(isHostWindowOpen(start, end, null, new Date('2026-03-09T11:30:00Z'))).toBe(true);
    });

    it('opens the default lead time before start', () => {
        const justInside = new Date(start.getTime() - (DEFAULT_HOST_LEAD_MINUTES - 1) * 60_000);
        expect(isHostWindowOpen(start, end, null, justInside)).toBe(true);
    });

    it('stays shut for a class that is still far away', () => {
        expect(isHostWindowOpen(start, end, null, new Date('2026-03-09T10:00:00Z'))).toBe(false);
        expect(isHostWindowOpen(start, end, null, new Date('2026-02-16T11:00:00Z'))).toBe(false);
    });

    it("honours the session's own waiting-room window when it has one", () => {
        const fortyMinsEarly = new Date('2026-03-09T10:20:00Z');
        expect(isHostWindowOpen(start, end, null, fortyMinsEarly)).toBe(false);
        expect(isHostWindowOpen(start, end, 60, fortyMinsEarly)).toBe(true);
    });

    it('closes once the session is over', () => {
        expect(isHostWindowOpen(start, end, null, new Date('2026-03-09T12:16:00Z'))).toBe(false);
    });

    it('is shut rather than throwing on an unparseable time', () => {
        expect(isHostWindowOpen(new Date('nope'), end, null, start)).toBe(false);
    });
});

describe('classStartInstant / isTooEarlyToHost', () => {
    it('reads the class time in the class timezone, not the browser one', () => {
        expect(classStartInstant('2026-12-30', '19:30:00', 'Asia/Kolkata')?.toISOString()).toBe(
            '2026-12-30T14:00:00.000Z'
        );
        expect(classStartInstant('2026-12-30', '19:30', 'Not/AZone')).toBeInstanceOf(Date);
        expect(classStartInstant(null, '19:30', 'Asia/Kolkata')).toBeNull();
    });

    it('warns the evening before, not at class time or after it', () => {
        const start = new Date('2026-12-30T14:00:00Z');
        expect(isTooEarlyToHost(start, null, new Date('2026-12-29T16:02:00Z'))).toBe(true);
        expect(isTooEarlyToHost(start, null, new Date('2026-12-30T13:46:00Z'))).toBe(false);
        expect(isTooEarlyToHost(start, '60', new Date('2026-12-30T13:10:00Z'))).toBe(false);
        expect(isTooEarlyToHost(start, null, new Date('2026-12-30T16:00:00Z'))).toBe(false);
    });
});
