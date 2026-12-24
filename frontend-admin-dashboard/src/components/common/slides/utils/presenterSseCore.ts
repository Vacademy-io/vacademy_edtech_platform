/**
 * Presenter SSE connection with reconnect, used by the web presenter and the classroom
 * panel (panel/volt/presenterSse.ts wraps it with the panel's key store).
 *
 * Wire facts (community-service AdminSessionController.presenterStream):
 *   GET {BASE}/community-service/engage/admin/{sessionId}?presenter_token=<key>
 *   A 3 h SseEmitter with 'presenter_heartbeat' every 30 s.
 *   Events: 'participants' (full list), 'session_state_presenter'
 *   ({sessionStatus, currentSlideIndex, totalSlides} on connect, {sessionStatus:
 *   'FINISHED'} on finish). Game Show sessions also send 'game_answer_count'
 *   ({slide_id, answered, players}) and add answer_open_at / game_phase / serverTime to the
 *   initial state. EventSource cannot set headers, so the presenter key goes in
 *   the query as presenter_token, a name the server's log redaction recognises. Never log
 *   the stream URL.
 *
 * The backend keeps ONE presenter emitter per session: a second connection completes the
 * first. Callers must hold exactly one connection per session.
 */

export type PresenterSseStatus = 'connecting' | 'connected' | 'reconnecting' | 'closed';

export interface PresenterSseParticipant {
    username: string;
    user_id?: string | null;
    name?: string | null;
    email?: string | null;
    status?: string | null;
    joined_at?: string | null;
    last_active_at?: string | null;
    /** Game avatar id (built-in emoji id or img_… photo). */
    avatar?: string | null;
}

export interface PresenterSseState {
    sessionStatus?: string;
    currentSlideIndex?: number;
    totalSlides?: number;
    slideStartTimestamp?: number | null;
    /** Server clock (epoch ms) when the state was sent. */
    serverTime?: number;
    /** Game Show only. */
    answer_open_at?: number | null;
    game_phase?: string | null;
}

/** Game Show: answered count on the current question (slide_id null off a question). */
export interface PresenterGameAnswerCount {
    slide_id: string | null;
    answered: number;
    players: number;
}

export interface PresenterSseHandlers<
    P extends PresenterSseParticipant = PresenterSseParticipant,
    S extends PresenterSseState = PresenterSseState,
> {
    onParticipants?: (participants: P[]) => void;
    onState?: (state: S) => void;
    onStatus?: (status: PresenterSseStatus) => void;
    /** Game Show: 'game_answer_count' events. */
    onGameAnswerCount?: (count: PresenterGameAnswerCount) => void;
    /** The server refused the presenter key. The connection has closed itself. */
    onRefused?: () => void;
}

export interface PresenterSseConnection {
    readonly sessionId: string;
    getStatus(): PresenterSseStatus;
    /** Drop the current stream and connect again now. */
    reconnect(): void;
    close(): void;
}

export interface PresenterSseDeps {
    /** Stream URL for the session, with its presenter key in the query. */
    streamUrl: (sessionId: string) => string;
    /** Asked after the browser gives up on the stream: true when the key is refused. */
    isStreamKeyRefused: (sessionId: string) => Promise<boolean>;
    /** Prefix for console errors. */
    logTag?: string;
}

/** No event at all (heartbeats are every 30 s) for this long = a dead stream. */
const STALE_MS = 75 * 1000;
const MAX_BACKOFF_MS = 30 * 1000;

function parseJson<T>(raw: unknown): T | null {
    if (typeof raw !== 'string') return null;
    try {
        return JSON.parse(raw) as T;
    } catch {
        return null;
    }
}

export function createPresenterSse<
    P extends PresenterSseParticipant = PresenterSseParticipant,
    S extends PresenterSseState = PresenterSseState,
>(
    sessionId: string,
    handlers: PresenterSseHandlers<P, S>,
    deps: PresenterSseDeps
): PresenterSseConnection {
    let source: EventSource | null = null;
    let status: PresenterSseStatus = 'connecting';
    let closed = false;
    let failures = 0;
    let retryTimer: number | undefined;
    let lastEventAt = Date.now();

    const setStatus = (next: PresenterSseStatus) => {
        if (status === next) return;
        status = next;
        handlers.onStatus?.(next);
    };

    const touch = () => {
        lastEventAt = Date.now();
    };

    const onParticipants = (event: MessageEvent) => {
        touch();
        const list = parseJson<unknown>(event.data);
        if (Array.isArray(list)) handlers.onParticipants?.(list as P[]);
    };

    const onState = (event: MessageEvent) => {
        touch();
        const state = parseJson<S & { participants?: unknown }>(event.data);
        if (!state) return;
        // The presenter state can also carry the participants list.
        if (Array.isArray(state.participants)) {
            handlers.onParticipants?.(state.participants as P[]);
        }
        handlers.onState?.(state);
        if (state.sessionStatus === 'FINISHED') close();
    };

    const onGameAnswerCount = (event: MessageEvent) => {
        touch();
        const count = parseJson<PresenterGameAnswerCount>(event.data);
        if (count && typeof count === 'object') handlers.onGameAnswerCount?.(count);
    };

    const detach = () => {
        if (!source) return;
        source.removeEventListener('participants', onParticipants as EventListener);
        source.removeEventListener('session_state_presenter', onState as EventListener);
        source.removeEventListener('game_answer_count', onGameAnswerCount as EventListener);
        source.removeEventListener('presenter_heartbeat', touch);
        source.onopen = null;
        source.onerror = null;
        source.close();
        source = null;
    };

    const scheduleRetry = () => {
        if (closed) return;
        window.clearTimeout(retryTimer);
        const delay = Math.min(MAX_BACKOFF_MS, 1000 * Math.pow(2, Math.min(failures, 5)));
        retryTimer = window.setTimeout(connect, delay);
    };

    function connect() {
        if (closed) return;
        detach();
        setStatus(failures > 0 ? 'reconnecting' : 'connecting');
        touch();
        let next: EventSource;
        try {
            next = new EventSource(deps.streamUrl(sessionId), { withCredentials: true });
        } catch (error) {
            console.error(`${deps.logTag || '[volt]'} EventSource failed`, error);
            failures += 1;
            scheduleRetry();
            return;
        }
        source = next;
        next.onopen = () => {
            touch();
            failures = 0;
            setStatus('connected');
        };
        next.addEventListener('participants', onParticipants as EventListener);
        next.addEventListener('session_state_presenter', onState as EventListener);
        next.addEventListener('game_answer_count', onGameAnswerCount as EventListener);
        next.addEventListener('presenter_heartbeat', touch);
        next.onerror = () => {
            if (closed || source !== next) return;
            failures += 1;
            if (next.readyState === EventSource.CLOSED) {
                // The browser gave up (HTTP error / bad content type): a refused key
                // never heals, anything else we retry ourselves.
                setStatus('reconnecting');
                void deps.isStreamKeyRefused(sessionId).then((refused) => {
                    if (closed || source !== next) return;
                    if (refused) {
                        close();
                        handlers.onRefused?.();
                    } else {
                        scheduleRetry();
                    }
                });
            } else {
                // readyState CONNECTING: the browser is already retrying.
                setStatus('reconnecting');
            }
        };
    }

    // Half-open sockets on school Wi-Fi never fire onerror; the 30 s heartbeat
    // lets us notice and reconnect.
    const watchdog = window.setInterval(() => {
        if (closed) return;
        if (Date.now() - lastEventAt > STALE_MS) {
            failures += 1;
            connect();
        }
    }, 15 * 1000);

    function close() {
        if (closed) return;
        closed = true;
        window.clearTimeout(retryTimer);
        window.clearInterval(watchdog);
        detach();
        setStatus('closed');
    }

    connect();

    return {
        sessionId,
        getStatus: () => status,
        reconnect: () => {
            if (closed) return;
            failures = 0;
            connect();
        },
        close,
    };
}
