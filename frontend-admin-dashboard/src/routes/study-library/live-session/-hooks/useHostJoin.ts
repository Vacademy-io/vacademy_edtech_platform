/**
 * "Start as host" for a live session, for every provider we can host into.
 *
 * This used to live inline in the session detail page, which meant the list
 * cards had no way to start a class — you had to open a session first. It also
 * meant Zoho sessions had no host entry point anywhere: the detail page's
 * resolver returned null for them and fell back to the participant link, even
 * though the backend has had a pre-signed Zoho start link all along
 * (`meeting/session-links` → `hostUrl`). Both call sites now share this hook,
 * so a provider added here shows up on the card and the detail page at once.
 *
 * Resolution order per session:
 *   BBB / Zoom / Google Meet / Zoho → a real host action
 *   AI class → open the page on the learner portal where staff run it
 *   anything else with a meeting URL → open that external link
 *   nothing                          → null, caller decides the fallback
 */
import { useCallback, useMemo, useRef } from 'react';
import { useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';
import { isNative } from '@/native/platform';
import { openInAppMeeting } from '@/native/vacademyMeet';
import { watchHostedClassTab } from '@/components/live-class-feedback/hostedClassWatch';
import { askToStartAgain } from '@/components/live-class-popup/class-ended';
import { announceClassPopupBlocked } from '@/components/live-class-popup/class-popup-blocked';
import { getLearnerPortalUrl } from '@/lib/learner-portal-url';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { StreamingPlatform } from '../-constants/enums';
import { fetchSessionDetails, pastedClassLink } from './useSessionDetails';
import { getAiClassAssistTicket } from '../-services/ai-class';
import { isAiClassLinkType, refusalSentence } from '../-utils/ai-class';

/** What the resolver needs to know about a session. Deliberately structural so
 *  both the list card (flat search row) and the detail page (schedule object)
 *  can satisfy it without adapters. */
export interface HostJoinTarget {
    sessionId: string;
    scheduleId: string;
    /** `link_type` — 'bbb' | 'zoom' | 'google meet' | 'zoho' | 'youtube' | … */
    linkType?: string | null;
    /** custom_meeting_link ?? default_meet_link, for providers we can't host. */
    meetingLink?: string | null;
    /** Day-level default class link, used when there is no meeting link. */
    defaultClassLink?: string | null;
}

export type HostActionKind = 'host' | 'external' | 'assist';

export interface HostAction {
    /**
     * 'host' → we start the meeting as moderator. 'external' → we just open a URL.
     * 'assist' → an AI class, run alongside the AI teacher.
     */
    kind: HostActionKind;
    run: () => void | Promise<void>;
}

const norm = (value?: string | null) => (value ?? '').trim().toLowerCase();

const isBbb = (linkType?: string | null) => {
    const v = norm(linkType);
    return v === StreamingPlatform.BBB || v === 'bbb_meeting';
};
const isZoom = (linkType?: string | null) => {
    const v = norm(linkType);
    return v === StreamingPlatform.ZOOM || v === 'zoom_meeting';
};
const isMeet = (linkType?: string | null) => {
    const v = norm(linkType);
    return v === StreamingPlatform.MEET || v === 'google_meet' || v === 'googlemeet';
};
const isZoho = (linkType?: string | null) => {
    const v = norm(linkType);
    return v === StreamingPlatform.ZOHO || v === 'zoho_meeting';
};

const isHttpUrl = (url?: string | null): url is string => /^https?:\/\//i.test((url ?? '').trim());

/** Only ever hand window.open an http(s) URL — a null/garbage host link must
 *  not open about:blank or, worse, a javascript: URL from stored data. */
const openExternal = (url?: string | null): boolean => {
    if (!isHttpUrl(url)) return false;
    window.open(url.trim(), '_blank', 'noopener,noreferrer');
    return true;
};

/** Like openExternal, but keeps the tab so closing it (the class is over) can open the tutor feedback form.
 *  The child's opener is cut, so it cannot reach this page, as with noopener. The native app's WebView
 *  has no tabs to watch, so it keeps the plain open. */
const openHostTab = (url: string | null | undefined, scheduleId: string): boolean => {
    if (isNative()) return openExternal(url);
    if (!isHttpUrl(url)) return false;
    const tab = window.open(url.trim(), '_blank');
    if (!tab) return false;
    tab.opener = null;
    watchHostedClassTab(scheduleId, tab);
    return true;
};

/** Google needs a few seconds to apply a co-host it was just told about; a Meet tab opened
 *  sooner treats the teacher as a participant and parks them in the lobby. */
const COHOST_SETTLE_MS = 5000;

const wait = (ms: number) => new Promise<void>((resolve) => setTimeout(resolve, ms));

/** A blank tab opened inside the click. Navigating it later is not popup-blocked, whereas a
 *  window.open after the API call plus the co-host wait would be. Web only: the native app's
 *  WebView has no popup blocker, and a blank window.open there could replace the app screen. */
const openPendingTab = (text = 'Opening Google Meet…'): Window | null => {
    if (isNative()) return null;
    const tab = window.open('', '_blank');
    if (!tab) return null;
    tab.opener = null;
    try {
        tab.document.title = text;
        tab.document.body.textContent = text;
    } catch {
        /* cosmetic only */
    }
    return tab;
};

export function useHostJoin() {
    const navigate = useNavigate();
    const { t } = useTranslation('studyLibraryAiClass');
    // Only the blank tab's text uses it; read through a ref so startBbb keeps one identity, as before.
    const { t: tPopup } = useTranslation('liveClassPopupBlocked');
    const tPopupRef = useRef(tPopup);
    tPopupRef.current = tPopup;

    /** An AI class is run from the learner portal, with a short-lived ticket for this person. */
    const runAiClass = useCallback(
        async (scheduleId: string): Promise<void> => {
            // Opened inside the click, so the browser does not block it after the request.
            const pendingTab = openPendingTab(t('run.opening'));
            try {
                const { path } = await getAiClassAssistTicket(scheduleId);
                const url = getLearnerPortalUrl(
                    path,
                    useInstituteDetailsStore.getState().instituteDetails?.learner_portal_base_url
                );
                if (pendingTab && !pendingTab.closed) pendingTab.location.href = url;
                else window.open(url, '_blank', 'noopener');
            } catch (error) {
                pendingTab?.close();
                toast.error(refusalSentence(error) ?? t('run.failed'));
            }
        },
        [t]
    );

    /**
     * BBB: the backend auto-creates the room if it doesn't exist yet, so this
     * genuinely starts the class. The two non-happy-path statuses are not
     * errors and must keep their behaviour — MEETING_ENDED offers a fresh room,
     * RECREATE_BLOCKED refuses to strand learners already sitting in the old one.
     */
    const startBbb = useCallback(
        async (scheduleId: string, recreate = false): Promise<void> => {
            // Opened inside the click. A tab opened after the join request is stopped by pop-up
            // blockers (Safari always, Chrome and Edge when the request is slow), and the teacher
            // saw nothing happen. On the web a null tab here means the blocker is on.
            const pendingTab = openPendingTab(
                tPopupRef.current('opening', { defaultValue: 'Opening the class…' })
            );
            try {
                const response = await authenticatedAxiosInstance.get(
                    `${BASE_URL}/admin-core-service/live-sessions/provider/meeting/join`,
                    { params: { scheduleId, role: 'MODERATOR', recreate } }
                );

                if (response.data?.status === 'MEETING_ENDED') {
                    pendingTab?.close();
                    // Asked in the page, not with window.confirm: that froze this page before the
                    // blank tab above could close, and the tab hid the question.
                    askToStartAgain(() => void startBbb(scheduleId, true));
                    return;
                }

                if (response.data?.status === 'RECREATE_BLOCKED') {
                    pendingTab?.close();
                    toast.error(
                        response.data?.message ||
                            'This class is still active. Please join the existing class instead of starting a new one.'
                    );
                    return;
                }

                const joinUrl = response.data?.joinUrl;
                // Vacademy Admin app builds with the VacademyMeet plugin open the class in their own
                // meeting screen, where a tablet can share its screen. Everywhere else (web, older
                // app builds, other flavors) this is false and the class opens exactly as before.
                if (await openInAppMeeting(joinUrl)) {
                    pendingTab?.close();
                    return;
                }

                if (!isHttpUrl(joinUrl)) {
                    pendingTab?.close();
                    toast.error('Failed to get host join URL');
                    return;
                }
                const url = joinUrl.trim();
                // The native app's WebView has no pop-up blocker and no blank tab.
                if (isNative()) {
                    openExternal(url);
                    return;
                }
                if (pendingTab && !pendingTab.closed) {
                    pendingTab.location.href = url;
                    return;
                }
                // No blank tab: the blocker stopped it (or it was closed meanwhile). Try once more;
                // if that is blocked too, the layout offers the link from a fresh click, with the
                // steps to allow pop-ups for this site.
                const tab = window.open(url, '_blank');
                if (tab) tab.opener = null;
                else announceClassPopupBlocked(url);
            } catch (err) {
                pendingTab?.close();
                console.error('Failed to join as host:', err);
                toast.error('Failed to start session. Please try again.');
            }
        },
        []
    );

    /**
     * Zoom: go to the in-app host embed route, which mounts the Web Meeting SDK
     * with role=1 and a ZAK minted per request. Deliberately NOT the stored
     * start url — that ZAK expires in ~2h, so on a recurring session it is dead
     * long before the class runs.
     *
     * That route only works for a meeting Vacademy created. When the class carries a link
     * somebody pasted in (the teacher's own Zoom), there is no meeting to host here: the
     * teacher's Zoom opens instead. The link alone does not tell the two apart (a meeting we
     * created stores its join link in the same field), so the class's details decide.
     */
    const startZoom = useCallback(
        async (
            sessionId: string,
            scheduleId: string,
            classLink?: string | null
        ): Promise<void> => {
            const hostInApp = () =>
                void navigate({
                    to: '/study-library/live-session/host/$scheduleId',
                    params: { scheduleId },
                    search: { sessionId },
                });
            if (!isHttpUrl(classLink)) {
                hostInApp();
                return;
            }
            // Opened inside the click, so the browser does not block it after the request.
            const pendingTab = openPendingTab(
                tPopupRef.current('opening', { defaultValue: 'Opening the class…' })
            );
            let url = classLink.trim();
            try {
                const details = await fetchSessionDetails(scheduleId);
                const pasted = pastedClassLink(details);
                if (!pasted) {
                    pendingTab?.close();
                    hostInApp();
                    return;
                }
                url = pasted;
            } catch {
                // The link we already have still gets the teacher into the class.
            }
            if (pendingTab && !pendingTab.closed) {
                pendingTab.location.href = url;
                watchHostedClassTab(scheduleId, pendingTab);
            } else if (!openHostTab(url, scheduleId) && !isNative()) {
                announceClassPopupBlocked(url);
            }
        },
        [navigate]
    );

    /** Google Meet is a plain URL join; the organizer reminder matters because
     *  auto-recording only fires when the host is signed in as the organizer. */
    const startMeet = useCallback(async (scheduleId: string): Promise<void> => {
        const pendingTab = openPendingTab();
        try {
            const response = await authenticatedAxiosInstance.get(
                `${BASE_URL}/admin-core-service/live-sessions/provider/meeting/google-meet-join`,
                { params: { scheduleId } }
            );
            const joinUrl = response.data?.joinUrl;
            const organizerEmail = response.data?.organizerEmail;
            const cohostEmail = response.data?.cohostEmail;
            if (!isHttpUrl(joinUrl)) {
                pendingTab?.close();
                toast.error('Failed to get the Google Meet link');
                return;
            }
            if (response.data?.cohostJustAdded) {
                toast.info('Setting up your host controls in Google Meet…');
                await wait(COHOST_SETTLE_MS);
            }
            if (pendingTab && !pendingTab.closed) {
                pendingTab.location.href = joinUrl.trim();
                watchHostedClassTab(scheduleId, pendingTab);
            } else {
                openHostTab(joinUrl, scheduleId);
            }
            if (cohostEmail) {
                toast.info(`Open Meet signed in to ${cohostEmail} to get host controls.`);
            } else if (organizerEmail) {
                toast.info(`Open Meet signed in to ${organizerEmail} so the session records.`);
            }
        } catch (err) {
            pendingTab?.close();
            console.error('Failed to start Google Meet as host:', err);
            toast.error('Failed to start session. Please try again.');
        }
    }, []);

    /**
     * Zoho: `hostUrl` is a pre-signed startLink that drops the host straight in
     * without the name/email form. It is null when the occurrence was never
     * provisioned, which is why the fallback to the participant link matters —
     * a dead button at class time is the worst outcome here.
     */
    const startZoho = useCallback(
        async (scheduleId: string, fallbackLink?: string | null): Promise<void> => {
            try {
                const response = await authenticatedAxiosInstance.get(
                    `${BASE_URL}/admin-core-service/live-sessions/provider/meeting/session-links`,
                    { params: { scheduleId } }
                );
                if (openHostTab(response.data?.hostUrl, scheduleId)) return;
                if (openExternal(response.data?.joinUrl) || openExternal(fallbackLink)) {
                    toast.info('Opened the class link — no host link is available for this session.');
                    return;
                }
                toast.error('Failed to get the host link for this session');
            } catch (err) {
                console.error('Failed to start Zoho meeting as host:', err);
                if (openExternal(fallbackLink)) return;
                toast.error('Failed to start session. Please try again.');
            }
        },
        []
    );

    /**
     * The single source of truth for "what does the primary button on this
     * session do?". Returns null only when there is neither a host flow nor any
     * URL to open, so the caller can fall back to opening the session page.
     */
    const resolveHostAction = useCallback(
        (target: HostJoinTarget): HostAction | null => {
            const { sessionId, scheduleId, linkType, meetingLink, defaultClassLink } = target;
            // The AI teacher teaches; staff can run the class with it.
            if (isAiClassLinkType(linkType)) {
                return scheduleId ? { kind: 'assist', run: () => runAiClass(scheduleId) } : null;
            }
            const externalLink = meetingLink || defaultClassLink;

            if (scheduleId) {
                if (isBbb(linkType)) return { kind: 'host', run: () => startBbb(scheduleId) };
                if (isZoom(linkType))
                    return {
                        kind: 'host',
                        run: () => startZoom(sessionId, scheduleId, meetingLink),
                    };
                if (isMeet(linkType)) return { kind: 'host', run: () => startMeet(scheduleId) };
                if (isZoho(linkType))
                    return { kind: 'host', run: () => startZoho(scheduleId, externalLink) };
            }

            // YouTube, "other", or any custom/external link an institute pasted
            // in: there is no host role to claim, but the class still has a URL
            // and opening it from the card beats making someone dig for it.
            if (/^https?:\/\//i.test((externalLink ?? '').trim())) {
                return {
                    kind: 'external',
                    run: () => {
                        openExternal(externalLink);
                    },
                };
            }

            return null;
        },
        [startBbb, startZoom, startMeet, startZoho, runAiClass]
    );

    return useMemo(
        () => ({ resolveHostAction, startBbb, startZoom, startMeet, startZoho, runAiClass }),
        [resolveHostAction, startBbb, startZoom, startMeet, startZoho, runAiClass]
    );
}
