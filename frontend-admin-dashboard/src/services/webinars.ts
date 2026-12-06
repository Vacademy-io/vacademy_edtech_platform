import { useEffect, useState } from 'react';
import axios from 'axios';
import { useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL, GET_PUBLIC_URL_PUBLIC, WEBINARS_BASE_URL } from '@/constants/urls';
import { isNative } from '@/native/platform';

/** A webinar published from the health-check dashboard. Times are ISO-8601 instants (UTC). */
export interface WebinarDto {
    id: string;
    title: string;
    description: string | null;
    startsAt: string;
    endsAt: string;
    /** Link admins open to join; null until the super admin adds it. */
    joinUrl: string | null;
    /** Recording, once added: an uploaded video file or any video link. */
    recordingUrl: string | null;
    /**
     * The webinar's live class. Sent to the admins of every institute: their Join drops them
     * straight into the class (see joinLiveClass). Null for other roles, who use joinUrl.
     */
    liveScheduleId?: string | null;
    active: boolean;
}

export type WebinarPhase = 'live' | 'upcoming' | 'past';

/** LIVE from start until end. Same rule as the health-check Webinars page. */
export function webinarPhase(
    w: Pick<WebinarDto, 'startsAt' | 'endsAt'>,
    now: number
): WebinarPhase {
    if (now >= Date.parse(w.endsAt)) return 'past';
    if (now >= Date.parse(w.startsAt)) return 'live';
    return 'upcoming';
}

/** What the dock's Webinars button shows. */
export interface WebinarRail {
    /** LIVE while any webinar runs; otherwise "upcoming" while any is scheduled. */
    state: 'live' | 'upcoming' | 'none';
    /** The soonest upcoming webinar, when state is "upcoming": the one the countdown is for. */
    next?: WebinarDto;
}

export function webinarRailState(webinars: WebinarDto[] | undefined, now: number): WebinarRail {
    const rows = webinars ?? [];
    if (rows.some((w) => webinarPhase(w, now) === 'live')) return { state: 'live' };
    const next = rows
        .filter((w) => webinarPhase(w, now) === 'upcoming')
        .sort((a, b) => Date.parse(a.startsAt) - Date.parse(b.startsAt))[0];
    return next ? { state: 'upcoming', next } : { state: 'none' };
}

/**
 * Time left before a start, split for the rail's short countdown: "2d 4h" while a day or more
 * is left, "3h 20m" while an hour or more is, then "20m". Minutes round up, so the last minute
 * reads "1m" rather than "0m".
 */
export function countdownParts(msLeft: number): {
    unit: 'days' | 'hours' | 'minutes';
    d: number;
    h: number;
    m: number;
} {
    const totalMinutes = Math.max(1, Math.ceil(msLeft / 60000));
    const d = Math.floor(totalMinutes / (24 * 60));
    const h = Math.floor((totalMinutes % (24 * 60)) / 60);
    const m = totalMinutes % 60;
    return { unit: d > 0 ? 'days' : h > 0 ? 'hours' : 'minutes', d, h, m };
}

/**
 * Only absolute http(s) links are opened. The API already refuses anything else; this keeps a
 * javascript: link from ever reaching window.open should a bad row get in some other way.
 */
export function safeLink(url: string | null | undefined): string | null {
    if (!url) return null;
    try {
        const parsed = new URL(url);
        return parsed.protocol === 'https:' || parsed.protocol === 'http:' ? parsed.href : null;
    } catch {
        return null;
    }
}

/**
 * Published webinars, newest first. Unlike the Training/roadmap bodies this is fetched as soon as
 * the dock shows: the rail has to know on every page whether a webinar is live right now. The list
 * is a few dozen short rows.
 */
export function useWebinars(enabled: boolean) {
    return useQuery({
        queryKey: ['webinars'],
        // Always a list: the dock, its clock and the panel all iterate it, and a body that is
        // not an array (an error page, an empty response) would crash every admin page.
        queryFn: async () => {
            const data = (await authenticatedAxiosInstance.get<WebinarDto[]>(WEBINARS_BASE_URL)).data;
            return Array.isArray(data) ? data : [];
        },
        staleTime: 5 * 60 * 1000,
        // Mounted on every admin page: one retry, not the default three, if the call fails.
        retry: 1,
        enabled,
    });
}

/** What the webinar dialog reads from the webinar's live class. */
export interface WebinarClassInfo {
    /** The class cover: the same picture its public registration page shows. */
    coverUrl: string | null;
    /** The class's public registration page, which admins share with their team. */
    registrationUrl: string | null;
}

/**
 * The cover image and public registration link of the webinar's live class. Read through the
 * no-login calls that page itself makes (the guest session lookup, then a public file link),
 * because the class belongs to another institute than the admin's. Both are null when the class
 * is paid and so refuses the guest lookup; a cover that will not load leaves the link intact.
 */
export function useWebinarClass(scheduleId: string | null | undefined) {
    return useQuery({
        queryKey: ['webinar-class', scheduleId],
        queryFn: async (): Promise<WebinarClassInfo> => {
            const { data: session } = await axios.get<{
                coverFileId?: string | null;
                registrationFormLinkForPublicSessions?: string | null;
            }>(`${BASE_URL}/admin-core-service/live-session/guest/get-session-by-schedule-id`, {
                params: { scheduleId },
            });
            const registrationUrl = safeLink(session?.registrationFormLinkForPublicSessions);
            const fileId = session?.coverFileId;
            let coverUrl: string | null = null;
            if (fileId) {
                try {
                    const { data: url } = await axios.get<string>(GET_PUBLIC_URL_PUBLIC, {
                        params: { fileId, expiryDays: 1 },
                    });
                    coverUrl = safeLink(typeof url === 'string' ? url : null);
                } catch {
                    // No picture; the dialog and the invite link still work.
                }
            }
            return { coverUrl, registrationUrl };
        },
        enabled: !!scheduleId,
        // The file link is good for a day; re-read it well before then.
        staleTime: 30 * 60 * 1000,
        retry: 1,
    });
}

/** While nothing starts or ends within the hour, re-read the clock at least this often. */
const MAX_WAIT_MS = 5 * 60 * 1000;
/** Inside the last hour before a start, re-read every minute so "Starts in N min" stays right. */
const SOON_WAIT_MS = 60 * 1000;
const HOUR_MS = 60 * 60 * 1000;

/**
 * The current time, re-read exactly when the next webinar starts or ends, so the rail and the
 * panel flip to LIVE (and back) on time without polling every few seconds. With no webinar ahead
 * there is nothing that can change, so no timer runs at all.
 */
export function useWebinarClock(webinars: WebinarDto[] | undefined): number {
    const [now, setNow] = useState(() => Date.now());
    useEffect(() => {
        const current = Date.now();
        // New or refetched data after a quiet spell: catch the clock up first (this effect
        // runs again with the fresh value), or a webinar already under way reads as upcoming.
        if (current - now > 1000) {
            setNow(current);
            return;
        }
        const next = (webinars ?? [])
            .flatMap((w) => [Date.parse(w.startsAt), Date.parse(w.endsAt)])
            .filter((t) => t > current)
            .reduce((a, b) => Math.min(a, b), Infinity);
        if (!Number.isFinite(next)) return;
        const cap = next - current <= HOUR_MS ? SOON_WAIT_MS : MAX_WAIT_MS;
        const wait = Math.min(cap, Math.max(1000, next - current + 500));
        const id = window.setTimeout(() => setNow(Date.now()), wait);
        return () => window.clearTimeout(id);
    }, [webinars, now]);
    return now;
}

export type LiveJoinOutcome = 'joined' | 'notStarted' | 'ended' | 'failed';

/**
 * One-click join into a webinar's live class for a signed-in admin: the same BBB join call the
 * live-class pages use, which returns a join URL in the admin's own name and marks their
 * attendance. Call it straight from the click handler: the new tab is opened before the request,
 * because a window.open after an await is popup-blocked in Safari (the host-join hook does the
 * same). In the native app there is no popup blocker and a blank tab could replace the app
 * screen, so it opens the URL once it has one instead.
 */
export async function joinLiveClass(scheduleId: string): Promise<LiveJoinOutcome> {
    const tab = isNative() ? null : window.open('', '_blank');
    try {
        const { data } = await authenticatedAxiosInstance.get<{
            joinUrl?: string;
            status?: string;
        }>(`${BASE_URL}/admin-core-service/live-sessions/provider/meeting/join`, {
            params: { scheduleId, role: 'VIEWER' },
        });
        const url = safeLink(data?.joinUrl);
        if (url) {
            if (tab) {
                tab.opener = null;
                tab.location.href = url;
            } else {
                window.open(url, '_blank', 'noopener,noreferrer');
            }
            return 'joined';
        }
        tab?.close();
        return data?.status === 'NOT_STARTED' ? 'notStarted' : 'failed';
    } catch (error) {
        tab?.close();
        // A viewer arriving after the class ended gets a 400 "Meeting has ended".
        const status = (error as { response?: { status?: number } })?.response?.status;
        return status === 400 ? 'ended' : 'failed';
    }
}
