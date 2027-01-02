import { useCallback, useEffect, useRef, useState } from 'react';
import { useNavigate, useRouter } from '@tanstack/react-router';
import { runScreenAction, type ScreenArgs, type ScreenVerb } from './agent-bridge/screen-actions';
import { useAgentStore } from './agent-bridge/agent-store';
import { useTranslation } from 'react-i18next';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { getTokenFromCookie } from '@/lib/auth/sessionUtility';
import { TokenKey } from '@/constants/auth/tokens';
import { getInstituteId } from '@/constants/helper';
import {
    ASSISTANT_SESSION_INIT,
    ASSISTANT_SESSION_MESSAGE,
    ASSISTANT_SESSION_STREAM,
    ASSISTANT_SESSION_CLOSE,
    ASSISTANT_ACTION_CONFIRM,
    ASSISTANT_ACTION_CANCEL,
    ASSISTANT_SESSION_VIEW,
    ASSISTANT_SESSION_CONTINUE,
    ASSISTANT_ACTION_STATUS,
    ASSISTANT_SESSION_ATTACHMENT,
    ASSISTANT_UI_RESULT,
} from '@/constants/urls';
import { useSelectedStudentMirrorStore } from '@/stores/assistant/selected-student-mirror';
import type {
    AssistantActionProgress,
    AssistantActionRequestData,
    AssistantAttachment,
    AssistantNavigateData,
    AssistantActionStatus,
    AssistantChatView,
    AssistantErrorData,
    AssistantMessage,
    AssistantMessageData,
    AssistantPastChat,
    AssistantStatus,
    AssistantVideo,
} from './types';

interface StreamFrame {
    event: string;
    data: unknown;
}

/** Parse complete `event:/data:` SSE frames out of a text buffer; return the leftover. */
function parseSseBuffer(buffer: string): { frames: StreamFrame[]; rest: string } {
    const frames: StreamFrame[] = [];
    let rest = buffer;
    let sep = rest.indexOf('\n\n');
    while (sep !== -1) {
        const rawFrame = rest.slice(0, sep);
        rest = rest.slice(sep + 2);
        let event = 'message';
        const dataLines: string[] = [];
        for (const line of rawFrame.split('\n')) {
            if (line.startsWith('event:')) event = line.slice('event:'.length).trim();
            else if (line.startsWith('data:')) dataLines.push(line.slice('data:'.length).trim());
        }
        if (dataLines.length) {
            try {
                frames.push({ event, data: JSON.parse(dataLines.join('\n')) });
            } catch {
                // Ignore a malformed frame rather than breaking the stream.
            }
        }
        sep = rest.indexOf('\n\n');
    }
    return { frames, rest };
}

const CREDITS_EXHAUSTED_MSG =
    'AI credits are exhausted for your institute. Please add credits to keep using the assistant.';
const GENERIC_ERROR_MSG = 'Could not reach the assistant. Please try again in a moment.';

/** Friendly one-liners shown while a tool runs, so waits feel purposeful. */
const TOOL_ACTIVITY_LABELS: Record<string, string> = {
    search_help_knowledge: 'Searching help articles…',
    find_in_code: 'Reading how the portal works (up to a minute)…',
    learners: 'Searching learners…',
    learner_report: 'Fetching learner data…',
    get_payment_history: 'Fetching payment history…',
    get_fee_dues: 'Checking fee dues…',
    get_subscription_plans: 'Checking payment plans…',
    list_batch_learners: 'Loading the batch roster…',
    get_class_schedule: 'Checking the schedule…',
    get_institute_overview: 'Gathering institute stats…',
    trigger_full_report: 'Starting the full report…',
    update_learner_profile: 'Preparing the change…',
    manage_enrollment: 'Preparing the change…',
    find_batch: 'Finding the batch…',
    search_fee_records: 'Searching fee records…',
    get_collections_summary: 'Summing collections…',
    list_recent_enrollments: 'Loading recent enrollments…',
    find_assessment: 'Finding the assessment…',
    get_assessment_results: 'Loading submissions…',
    get_assessment_leaderboard: 'Loading the leaderboard…',
    list_announcements: 'Loading announcements…',
    send_announcement: 'Preparing the announcement…',
    load_tools: 'Loading the right tools…',
    crm_leads: 'Looking up leads…',
    crm_calls: 'Checking calls…',
    crm_meetings: 'Checking meetings…',
    crm_messages: 'Reading lead messages…',
    crm_reports: 'Running the CRM report…',
    crm_collections: 'Checking dues and collections…',
    crm_lead_activity: 'Preparing the change…',
    crm_lead_edit: 'Preparing the change…',
    crm_lead_merge: 'Preparing the change…',
    crm_lead_intake: 'Preparing the change…',
    crm_team_edit: 'Preparing the change…',
    crm_meetings_edit: 'Preparing the change…',
    search_capabilities: 'Checking how this is done…',
    read_attachment: 'Reading your file…',
    platform_action: 'Checking everything first…',
    open_page: 'Opening the page…',
    plan_platform_change: 'Working out the steps from the code (up to a few minutes)…',
    screen_look: 'Looking at the page…',
    screen_go: 'Opening the page…',
    screen_click: 'Clicking…',
    screen_type: 'Typing…',
    screen_choose: 'Choosing an option…',
    screen_point: 'Pointing it out…',
    propose_platform_change: 'Preparing the confirmation…',
    setup_status: 'Checking what is set up…',
    setup_apply: 'Preparing the change…',
};

/** How often a background action's card is polled for progress, and how long before giving up. */
const ACTION_POLL_MS = 2000;
const ACTION_POLL_MAX_MS = 30 * 60 * 1000;

/** Settled states of a background action's card (anything else keeps polling). */
const SETTLED = new Set(['executed', 'failed', 'cancelled', 'expired', 'denied', 'stalled']);

/** A navigate target from a `ui_navigate` event: an in-app path only, never another site. */
export function safeInternalPath(to: unknown): string | null {
    if (typeof to !== 'string' || !to.startsWith('/') || to.startsWith('//')) return null;
    return /^\/[A-Za-z0-9\-_/]*$/.test(to) ? to : null;
}

/**
 * The card's state after Confirm / Cancel, from the endpoint's status. 'pending': not settled (an
 * hourly limit, or a run that broke off) — the card stays open. 'executing': another Confirm of the
 * same card is already applying it, which is not a failure.
 */
export function actionStatusFrom(status: string): AssistantActionStatus {
    switch (status) {
        case 'executed':
            return 'executed';
        case 'cancelled':
            return 'cancelled';
        case 'pending':
            return 'pending';
        case 'executing':
            return 'applying';
        case 'expired':
            return 'expired';
        default:
            return 'failed';
    }
}

/** A card's detail or warning lines from the event: strings only, at most 20. */
export function cardLines(value: unknown): string[] | undefined {
    if (!Array.isArray(value)) return undefined;
    const lines = value.filter((v): v is string => typeof v === 'string' && v.trim() !== '');
    return lines.length ? lines.slice(0, 20) : undefined;
}

/**
 * Current page context sent with every message so the assistant can resolve
 * "this student" (route + the student open in the side view / profile overlay).
 * The route also tells the backend which tools to offer (e.g. the CRM tools on
 * CRM pages); it is only a hint and never decides what the user may see.
 * Read non-reactively at send time — always the state at the moment of asking.
 */
function getPageContext(): Record<string, unknown> {
    const student = useSelectedStudentMirrorStore.getState().student;
    return {
        route: typeof window !== 'undefined' ? window.location.pathname : '',
        // How the assistant may use the portal beside the chat: do (it clicks), show (it points), tell (words).
        mode: useAgentStore.getState().mode,
        ...(student ? { selected_student: student } : {}),
    };
}

/** Most follow-up chips shown under an answer, and the longest one kept. */
const MAX_FOLLOW_UPS = 3;
const MAX_FOLLOW_UP_CHARS = 120;

/**
 * Follow-up questions from a message event or a history message: strings only, trimmed, at most
 * three. Nothing when the answer came without any (they are never made up here).
 */
export function followUps(value: unknown): string[] | undefined {
    if (!Array.isArray(value)) return undefined;
    const out = value
        .filter((v): v is string => typeof v === 'string')
        .map((v) => v.trim())
        .filter((v) => v !== '' && v.length <= MAX_FOLLOW_UP_CHARS)
        .slice(0, MAX_FOLLOW_UPS);
    return out.length ? out : undefined;
}

/** Most video cards shown under an answer (the server sends at most this many). */
const MAX_VIDEOS = 3;

/**
 * Video cards from a message event or a history message: well-formed entries with an http(s)
 * link only, at most three. Nothing when the answer came without any.
 */
export function relatedVideos(value: unknown): AssistantVideo[] | undefined {
    if (!Array.isArray(value)) return undefined;
    const out: AssistantVideo[] = [];
    for (const v of value) {
        if (!v || typeof v !== 'object') continue;
        const { id, kind, title, section, url } = v as Record<string, unknown>;
        if (typeof id !== 'string' || !id || typeof title !== 'string' || !title.trim()) continue;
        if (kind !== 'training' && kind !== 'webinar') continue;
        if (typeof url !== 'string' || !/^https?:\/\//i.test(url)) continue;
        out.push({
            id,
            kind,
            title: title.trim(),
            section: typeof section === 'string' ? section.trim() : undefined,
            url,
        });
        if (out.length >= MAX_VIDEOS) break;
    }
    return out.length ? out : undefined;
}

/**
 * A history chat as panel messages. Its cards are read-only: one still open in its own chat is
 * shown as expired, since continuing the chat retires it.
 */
export function messagesFromHistory(view: AssistantChatView): AssistantMessage[] {
    return (view.messages ?? []).map((m) => {
        const base = { id: `history-${m.id}`, createdAt: m.created_at ?? undefined };
        if (m.role === 'action' && m.action) {
            const status: AssistantActionStatus =
                m.action.status === 'pending' ? 'expired' : m.action.status;
            return {
                ...base,
                role: 'action',
                content: m.action.summary || m.content,
                action: {
                    actionId: '',
                    summary: m.action.summary || m.content,
                    status,
                    details: cardLines(m.action.details),
                    warnings: cardLines(m.action.warnings),
                },
            };
        }
        return {
            ...base,
            role: m.role === 'user' ? 'user' : 'assistant',
            content: m.content ?? '',
            suggestions: m.role === 'assistant' ? followUps(m.suggestions) : undefined,
            videos: m.role === 'assistant' ? relatedVideos(m.videos) : undefined,
        };
    });
}

const nowIso = () => new Date().toISOString();

/**
 * Drives one Vacademy Assistant conversation: creates/reuses a session, posts
 * the user message through the authenticated axios instance (so it inherits the
 * `Authorization` + `clientId` headers and the `/ai-service` 401 exemption),
 * then reads the SSE answer via fetch (EventSource can't send the auth header).
 *
 * A chat picked from the history opens read-only (`pastChat`); continuing it
 * (explicitly, or by sending a message) reopens it on the server so new
 * questions go into the same conversation.
 */
export function useVacademyAssistant() {
    const { t } = useTranslation('dashboardIndex');
    const [messages, setMessages] = useState<AssistantMessage[]>([]);
    const [status, setStatus] = useState<AssistantStatus>('idle');
    const [error, setError] = useState<string | null>(null);
    /** Out of credits and the user can top up: the panel offers the top-up window. */
    const [topUpOffered, setTopUpOffered] = useState(false);
    /** What the assistant is doing right now (a tool's progress line), while it works. */
    const [activity, setActivity] = useState<string | null>(null);
    // The planner's live steps while it works out a change (from the stream's pings).
    const [planner, setPlanner] = useState<{ steps: string[]; elapsed: number } | null>(null);
    // The steps the assistant takes in the portal this turn (screen actions), shown as a timeline.
    const [screenSteps, setScreenSteps] = useState<{ steps: string[]; startedAt: number } | null>(null);
    const [sessionId, setSessionIdState] = useState<string | null>(null);
    const [pastChat, setPastChatState] = useState<AssistantPastChat | null>(null);
    const [loadingChat, setLoadingChat] = useState(false);
    const sessionIdRef = useRef<string | null>(null);
    const pastChatRef = useRef<AssistantPastChat | null>(null);
    const abortRef = useRef<AbortController | null>(null);
    const sendingRef = useRef(false);
    const navigate = useNavigate();
    const router = useRouter();
    /** Files attached for the next message. */
    const [attachments, setAttachments] = useState<AssistantAttachment[]>([]);
    const [attaching, setAttaching] = useState(false);
    /** Background actions being polled, by card id (cleared on unmount). */
    const pollsRef = useRef<Map<string, ReturnType<typeof setTimeout>>>(new Map());
    useEffect(() => {
        const polls = pollsRef.current;
        return () => {
            polls.forEach((timer) => clearTimeout(timer));
            polls.clear();
        };
    }, []);

    const setSessionId = useCallback((id: string | null) => {
        sessionIdRef.current = id;
        setSessionIdState(id);
    }, []);
    const setPastChat = useCallback((chat: AssistantPastChat | null) => {
        pastChatRef.current = chat;
        setPastChatState(chat);
    }, []);

    const appendToStreamingAssistant = useCallback((delta: string) => {
        setMessages((prev) => {
            const next = [...prev];
            const last = next[next.length - 1];
            if (last && last.role === 'assistant' && last.streaming) {
                next[next.length - 1] = { ...last, content: last.content + delta };
            } else {
                next.push({
                    id: crypto.randomUUID(),
                    role: 'assistant',
                    content: delta,
                    streaming: true,
                    createdAt: nowIso(),
                });
            }
            return next;
        });
    }, []);

    const finalizeAssistant = useCallback(
        (content: string, suggestions?: string[], videos?: AssistantVideo[]) => {
            setMessages((prev) => {
                const next = [...prev];
                const last = next[next.length - 1];
                if (last && last.role === 'assistant' && last.streaming) {
                    next[next.length - 1] = {
                        ...last,
                        content: content || last.content,
                        streaming: false,
                        suggestions,
                        videos,
                    };
                } else if (content) {
                    next.push({
                        id: crypto.randomUUID(),
                        role: 'assistant',
                        content,
                        streaming: false,
                        createdAt: nowIso(),
                        suggestions,
                        videos,
                    });
                }
                return next;
            });
        },
        []
    );

    /** Runs one screen action on the portal page and posts what the screen shows now. */
    const runUiAction = useCallback(
        async (sessionId: string, actionId: string, verb: ScreenVerb, args: ScreenArgs) => {
            let result: Record<string, unknown>;
            try {
                result = await runScreenAction(
                    verb,
                    args,
                    (to, search) =>
                        // The path comes from the assistant at run time, so it is not one of the typed routes.
                        navigate({ to, search } as unknown as Parameters<typeof navigate>[0]),
                    () =>
                        Object.keys(
                            (router as unknown as { routesByPath?: Record<string, unknown> })
                                .routesByPath ?? {}
                        ).filter((p) => !p.includes('$'))
                );
            } catch (e) {
                result = { ok: false, error: `The action failed on the page: ${String(e)}`.slice(0, 300) };
            }
            try {
                await authenticatedAxiosInstance.post(ASSISTANT_UI_RESULT(sessionId), {
                    action_id: actionId,
                    result: JSON.stringify(result).slice(0, 59000),
                });
            } catch {
                // The server then tells the assistant the portal did not answer.
            }
        },
        [navigate, router]
    );

    const runStream = useCallback(
        async (sessionId: string) => {
            const token = getTokenFromCookie(TokenKey.accessToken);
            const instituteId = getInstituteId();
            const controller = new AbortController();
            abortRef.current = controller;
            setStatus('streaming');

            try {
                const response = await fetch(ASSISTANT_SESSION_STREAM(sessionId), {
                    method: 'GET',
                    headers: {
                        Authorization: `Bearer ${token ?? ''}`,
                        ...(instituteId ? { clientId: instituteId } : {}),
                        Accept: 'text/event-stream',
                    },
                    signal: controller.signal,
                });

                if (!response.ok || !response.body) {
                    if (response.status === 402) {
                        setError(CREDITS_EXHAUSTED_MSG);
                    } else {
                        setError(GENERIC_ERROR_MSG);
                    }
                    setStatus('error');
                    return;
                }

                const reader = response.body.getReader();
                const decoder = new TextDecoder();
                let buffer = '';

                for (;;) {
                    const { value, done } = await reader.read();
                    if (done) break;
                    buffer += decoder.decode(value, { stream: true });
                    const { frames, rest } = parseSseBuffer(buffer);
                    buffer = rest;
                    for (const frame of frames) {
                        if (frame.event === 'token') {
                            const data = frame.data as { content?: string };
                            if (data?.content) {
                                setActivity(null);
                                setPlanner(null);
                                appendToStreamingAssistant(data.content);
                            }
                        } else if (frame.event === 'message') {
                            const data = frame.data as AssistantMessageData;
                            if (data?.type === 'assistant') {
                                setActivity(null);
                                setPlanner(null);
                                const meta = data.metadata as {
                                    suggestions?: unknown;
                                    videos?: unknown;
                                } | null;
                                finalizeAssistant(
                                    data.content || '',
                                    followUps(data.suggestions ?? meta?.suggestions),
                                    relatedVideos(data.videos ?? meta?.videos)
                                );
                            } else if (data?.type === 'tool_call') {
                                setPlanner(null);
                                // One progress line in a fixed slot (it replaces the previous
                                // one), so the conversation does not jump while tools run.
                                const toolName = String(
                                    (data.metadata as { tool_name?: string } | null)?.tool_name ??
                                        ''
                                );
                                setActivity(
                                    TOOL_ACTIVITY_LABELS[toolName] ??
                                        t('assistant.panel.activity.working')
                                );
                            }
                            // tool_result stays hidden — the answer summarizes it.
                        } else if (frame.event === 'ping') {
                            // Sent every few seconds while a long tool runs (the stream stays open).
                            const pingTool = String(
                                (frame.data as { tool?: string } | null)?.tool ?? ''
                            );
                            const label = TOOL_ACTIVITY_LABELS[pingTool];
                            if (label) setActivity(label);
                            const ping = frame.data as { steps?: unknown; elapsed?: unknown } | null;
                            if (Array.isArray(ping?.steps)) {
                                setPlanner({
                                    steps: ping.steps.filter(
                                        (x): x is string => typeof x === 'string'
                                    ),
                                    elapsed: Number(ping.elapsed) || 0,
                                });
                            }
                        } else if (frame.event === 'action_request') {
                            const data = frame.data as AssistantActionRequestData;
                            if (data?.action_id) {
                                setActivity(null);
                                setPlanner(null);
                                setMessages((prev) => [
                                    ...prev,
                                    {
                                        id: `action-${data.action_id}`,
                                        role: 'action',
                                        content: data.summary || 'Confirm this change?',
                                        createdAt: nowIso(),
                                        action: {
                                            actionId: data.action_id,
                                            summary: data.summary || '',
                                            status: 'pending',
                                            details: cardLines(data.details),
                                            warnings: cardLines(data.warnings),
                                        },
                                    },
                                ]);
                            }
                        } else if (frame.event === 'ui_action') {
                            // A screen action for the portal beside the chat: run it, post back the screen.
                            const data = frame.data as {
                                action_id?: string;
                                verb?: ScreenVerb;
                                args?: ScreenArgs;
                            };
                            if (data?.action_id && data.verb) {
                                const why =
                                    (typeof data.args?.why === 'string' && data.args.why.trim()) ||
                                    TOOL_ACTIVITY_LABELS[data.verb] ||
                                    t('assistant.panel.activity.working');
                                setActivity(why);
                                if (data.verb !== 'screen_look') {
                                    setScreenSteps((prev) => ({
                                        steps: [...(prev?.steps ?? []), why].slice(-30),
                                        startedAt: prev?.startedAt ?? Date.now(),
                                    }));
                                }
                                void runUiAction(sessionId, data.action_id, data.verb, data.args ?? {});
                            }
                        } else if (frame.event === 'ui_navigate') {
                            // The assistant opened a page: move the portal there, keep the chat open.
                            const data = frame.data as AssistantNavigateData;
                            const to = safeInternalPath(data?.to);
                            if (to) {
                                setActivity(
                                    (typeof data.reason === 'string' && data.reason.trim()) ||
                                        TOOL_ACTIVITY_LABELS.open_page ||
                                        null
                                );
                                const search =
                                    data.search && typeof data.search === 'object'
                                        ? data.search
                                        : {};
                                // The path comes from the assistant at run time, so it is not one of the typed routes.
                                navigate({ to, search } as unknown as Parameters<
                                    typeof navigate
                                >[0]);
                            }
                        } else if (frame.event === 'error') {
                            const data = frame.data as AssistantErrorData;
                            if (data?.code === 402 && data.message) {
                                // The reason is saved as the assistant's answer (next frame), with who can top up.
                                setTopUpOffered(data.action === 'top_up');
                            } else {
                                setError(
                                    data?.code === 402
                                        ? CREDITS_EXHAUSTED_MSG
                                        : data?.message || GENERIC_ERROR_MSG
                                );
                            }
                        }
                    }
                }
                setStatus((prev) => (prev === 'error' ? 'error' : 'idle'));
            } catch (e) {
                if ((e as Error)?.name === 'AbortError') return;
                setError('The assistant connection was interrupted. Please try again.');
                setStatus('error');
            } finally {
                setActivity(null);
                setPlanner(null);
                setScreenSteps(null);
                // A click still waiting for Allow can no longer be used; a spotlight fades a little later.
                const agent = useAgentStore.getState();
                agent.answer(false);
                setTimeout(() => {
                    const now = useAgentStore.getState();
                    if (!now.approval) {
                        now.spotlight(null);
                        now.moveCursor(null);
                    }
                }, 8000);
                // Any bubble still flagged streaming is now complete.
                setMessages((prev) =>
                    prev.map((m) => (m.streaming ? { ...m, streaming: false } : m))
                );
            }
        },
        [appendToStreamingAssistant, finalizeAssistant, navigate, runUiAction, t]
    );

    /**
     * Reopen the past chat on screen so new messages go into it. Its open cards were retired by
     * the server, so they are shown as expired. False when it could not be reopened.
     */
    const continueChat = useCallback(async (): Promise<boolean> => {
        const chat = pastChatRef.current;
        if (!chat) return true;
        try {
            await authenticatedAxiosInstance.post(ASSISTANT_SESSION_CONTINUE(chat.id));
        } catch {
            setError(t('assistant.panel.errors.continue'));
            return false;
        }
        setSessionId(chat.id);
        setPastChat(null);
        setMessages((prev) =>
            prev.map((m) =>
                m.action && (m.action.status === 'pending' || m.action.status === 'working')
                    ? { ...m, action: { ...m.action, status: 'expired' } }
                    : m
            )
        );
        return true;
    }, [setPastChat, setSessionId, t]);

    /** Posts one question and streams the answer; false when a past chat could not be reopened. */
    const sendNow = useCallback(
        async (trimmed: string): Promise<boolean> => {
            setError(null);
            setTopUpOffered(false);
            // Sending from a past chat continues it first.
            if (pastChatRef.current && !(await continueChat())) return false;
            const attached = attachments;
            setMessages((prev) => [
                ...prev.map((m) => (m.suggestions ? { ...m, suggestions: undefined } : m)),
                {
                    id: crypto.randomUUID(),
                    role: 'user',
                    content: trimmed,
                    createdAt: nowIso(),
                    attachments: attached.length ? attached : undefined,
                },
            ]);
            setAttachments([]);
            setStatus('connecting');

            try {
                const contextMeta: Record<string, unknown> = getPageContext();
                if (attached.length) {
                    contextMeta.attachments = attached.map((a) => ({
                        id: a.id,
                        filename: a.filename,
                        rows: a.rowCount,
                    }));
                }
                let sessionId = sessionIdRef.current;
                if (!sessionId) {
                    const resp = await authenticatedAxiosInstance.post(ASSISTANT_SESSION_INIT, {
                        initial_message: trimmed,
                        context_meta: contextMeta,
                    });
                    sessionId = resp.data?.session_id ?? null;
                    setSessionId(sessionId);
                } else {
                    await authenticatedAxiosInstance.post(ASSISTANT_SESSION_MESSAGE(sessionId), {
                        message: trimmed,
                        context_meta: contextMeta,
                    });
                }

                if (!sessionId) throw new Error('No session id returned');
                await runStream(sessionId);
            } catch (e) {
                const httpStatus = (e as { response?: { status?: number } })?.response?.status;
                setError(httpStatus === 402 ? CREDITS_EXHAUSTED_MSG : GENERIC_ERROR_MSG);
                setStatus('error');
            }
            return true;
        },
        [attachments, continueChat, runStream, setSessionId]
    );

    /** False when nothing was sent (empty, busy, another send starting, or the past chat did not reopen). */
    const sendMessage = useCallback(
        async (text: string): Promise<boolean> => {
            // A file on its own is a message too: say what was attached.
            const trimmed =
                text.trim() ||
                (attachments.length
                    ? t('assistant.panel.attach.sentAlone', {
                          name: attachments.map((a) => a.filename).join(', '),
                      })
                    : '');
            if (!trimmed || status === 'streaming' || status === 'connecting') return false;
            // One send at a time: reopening a past chat is awaited before the status changes.
            if (sendingRef.current) return false;
            sendingRef.current = true;
            try {
                return await sendNow(trimmed);
            } finally {
                sendingRef.current = false;
            }
        },
        [attachments, sendNow, status, t]
    );

    /**
     * Attach a CSV for the next message. The chat is started first if there is none yet, since a
     * file belongs to one chat. Returns an error message to show, or null.
     */
    const attachFile = useCallback(
        async (file: File): Promise<string | null> => {
            if (pastChatRef.current && !(await continueChat()))
                return t('assistant.panel.errors.continue');
            setAttaching(true);
            try {
                let sid = sessionIdRef.current;
                if (!sid) {
                    const resp = await authenticatedAxiosInstance.post(ASSISTANT_SESSION_INIT, {
                        context_meta: getPageContext(),
                    });
                    sid = resp.data?.session_id ?? null;
                    if (!sid) return t('assistant.panel.attach.failed');
                    setSessionId(sid);
                }
                const form = new FormData();
                form.append('file', file);
                const resp = await authenticatedAxiosInstance.post(
                    ASSISTANT_SESSION_ATTACHMENT(sid),
                    form,
                    {
                        headers: { 'Content-Type': 'multipart/form-data' },
                    }
                );
                const d = resp.data as { id?: string; filename?: string; row_count?: number };
                if (!d?.id) return t('assistant.panel.attach.failed');
                setAttachments((prev) => [
                    ...prev.filter((a) => a.id !== d.id),
                    {
                        id: d.id!,
                        filename: d.filename || file.name,
                        rowCount: Number(d.row_count) || 0,
                    },
                ]);
                return null;
            } catch (e) {
                const detail = (e as { response?: { data?: { detail?: unknown } } })?.response?.data
                    ?.detail;
                return typeof detail === 'string' ? detail : t('assistant.panel.attach.failed');
            } finally {
                setAttaching(false);
            }
        },
        [continueChat, setSessionId, t]
    );

    const removeAttachment = useCallback((id: string) => {
        setAttachments((prev) => prev.filter((a) => a.id !== id));
    }, []);

    const setActionStatus = useCallback(
        (
            actionId: string,
            status: AssistantActionStatus,
            extra?: { background?: boolean; progress?: AssistantActionProgress }
        ) => {
            setMessages((prev) =>
                prev.map((m) =>
                    m.action?.actionId === actionId
                        ? { ...m, action: { ...m.action, status, ...(extra ?? {}) } }
                        : m
                )
            );
        },
        []
    );

    const appendAssistantNote = useCallback((content: string) => {
        setMessages((prev) => [
            ...prev,
            { id: crypto.randomUUID(), role: 'assistant', content, createdAt: nowIso() },
        ]);
    }, []);

    /** Follow a background action's card until it settles, showing its progress on the card. */
    const pollAction = useCallback(
        (sessionId: string, actionId: string) => {
            const started = Date.now();
            const tick = async () => {
                pollsRef.current.delete(actionId);
                let data: {
                    status?: string;
                    progress?: AssistantActionProgress;
                    message?: string;
                    page?: string;
                } = {};
                try {
                    data = (
                        await authenticatedAxiosInstance.get(
                            ASSISTANT_ACTION_STATUS(sessionId, actionId)
                        )
                    ).data;
                } catch {
                    // A missed poll is retried below.
                }
                const status = String(data?.status || '').toLowerCase();
                if (SETTLED.has(status)) {
                    // Done: show the admin the page where the result is.
                    const resultPage = status === 'executed' ? safeInternalPath(data.page) : null;
                    if (resultPage) {
                        navigate({ to: resultPage } as unknown as Parameters<typeof navigate>[0]);
                        // In "Do it" mode the assistant then shows the result on that page (the right tab, the
                        // new record), as a short follow-up turn the admin sees in the chat.
                        if (useAgentStore.getState().mode === 'do') {
                            setTimeout(() => {
                                void sendNow(t('assistant.panel.agent.showResult'));
                            }, 1500);
                        }
                    }
                    setActionStatus(actionId, actionStatusFrom(status), {
                        background: false,
                        progress: data.progress ?? undefined,
                    });
                    appendAssistantNote(
                        data.message ||
                            (status === 'stalled'
                                ? t('assistant.panel.card.stalled')
                                : t('assistant.panel.card.failed'))
                    );
                    return;
                }
                if (status === 'executing') {
                    setActionStatus(actionId, 'applying', {
                        background: true,
                        progress: data.progress ?? undefined,
                    });
                }
                if (Date.now() - started < ACTION_POLL_MAX_MS) {
                    pollsRef.current.set(actionId, setTimeout(tick, ACTION_POLL_MS));
                }
            };
            pollsRef.current.set(actionId, setTimeout(tick, ACTION_POLL_MS));
        },
        [appendAssistantNote, navigate, sendNow, setActionStatus, t]
    );

    /** Confirm or cancel a pending write action (the nonce-backed card). */
    const resolveAction = useCallback(
        async (actionId: string, decision: 'confirm' | 'cancel') => {
            const sessionId = sessionIdRef.current;
            if (!sessionId || !actionId) return;
            setActionStatus(actionId, 'working');
            try {
                const url =
                    decision === 'confirm'
                        ? ASSISTANT_ACTION_CONFIRM(sessionId, actionId)
                        : ASSISTANT_ACTION_CANCEL(sessionId, actionId);
                const resp = await authenticatedAxiosInstance.post(url);
                const status = String(resp.data?.status || '').toLowerCase();
                if (status === 'executing' && resp.data?.background) {
                    // Runs in the background: the card shows its progress until it settles.
                    setActionStatus(actionId, 'applying', {
                        background: true,
                        progress: { step: '' },
                    });
                    pollAction(sessionId, actionId);
                    return;
                }
                const mapped = actionStatusFrom(status);
                setActionStatus(actionId, mapped);
                if (resp.data?.message) appendAssistantNote(String(resp.data.message));
            } catch {
                setActionStatus(actionId, 'pending');
                setError('Could not process that action. Please try again.');
            }
        },
        [appendAssistantNote, pollAction, setActionStatus]
    );

    /** Leave the live chat for an empty one; the live chat is closed (it stays in the history). */
    const reset = useCallback(async () => {
        abortRef.current?.abort();
        const sid = sessionIdRef.current;
        setSessionId(null);
        setPastChat(null);
        setMessages([]);
        setAttachments([]);
        setError(null);
        setTopUpOffered(false);
        setActivity(null);
        setPlanner(null);
        setStatus('idle');
        if (sid) {
            try {
                await authenticatedAxiosInstance.post(ASSISTANT_SESSION_CLOSE(sid));
            } catch {
                // Best-effort close; the session expires on its own otherwise.
            }
        }
    }, [setPastChat, setSessionId]);

    /**
     * Show a chat from the history, read-only until it is continued. Picking the live chat just
     * returns to it. False when the chat could not be loaded (the live chat stays on screen).
     */
    const openChat = useCallback(
        async (id: string): Promise<boolean> => {
            if (!id) return false;
            if (id === sessionIdRef.current || id === pastChatRef.current?.id) return true;
            setLoadingChat(true);
            setError(null);
            setTopUpOffered(false);
            let view: AssistantChatView | null = null;
            try {
                view = (await authenticatedAxiosInstance.get(ASSISTANT_SESSION_VIEW(id)))
                    .data as AssistantChatView;
            } catch {
                setError(t('assistant.panel.errors.loadChat'));
            }
            setLoadingChat(false);
            if (!view || !Array.isArray(view.messages)) return false;
            await reset();
            setMessages(messagesFromHistory(view));
            setPastChat({ id: view.id || id, title: view.title || '' });
            return true;
        },
        [reset, setPastChat, t]
    );

    /** Forget a chat the panel shows once it was deleted from the history. */
    const forgetChat = useCallback(
        (id: string) => {
            if (id === sessionIdRef.current || id === pastChatRef.current?.id) {
                abortRef.current?.abort();
                setSessionId(null);
                setPastChat(null);
                setMessages([]);
                setError(null);
                setTopUpOffered(false);
                setActivity(null);
                setPlanner(null);
                setStatus('idle');
            }
        },
        [setPastChat, setSessionId]
    );

    return {
        messages,
        status,
        error,
        topUpOffered,
        activity,
        sessionId,
        pastChat,
        loadingChat,
        sendMessage,
        reset,
        resolveAction,
        openChat,
        continueChat,
        forgetChat,
        attachments,
        planner,
        screenSteps,
        attaching,
        attachFile,
        removeAttachment,
    };
}
