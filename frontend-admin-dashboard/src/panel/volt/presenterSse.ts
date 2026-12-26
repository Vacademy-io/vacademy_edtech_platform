/**
 * Presenter SSE adapter (one connection per live session).
 *
 * Wire facts (readers[volt] §5-6, verified in community-service):
 *   GET {BASE}/community-service/engage/admin/{sessionId} (AdminSessionController
 *   .presenterStream) — a 3 h SseEmitter with 'presenter_heartbeat' every 30 s.
 *   Events: 'participants' (full list), 'session_state_presenter'
 *   ({sessionStatus, currentSlideIndex, totalSlides} on connect, {sessionStatus:
 *   'FINISHED'} on finish). EventSource cannot set headers, so a keyed session's
 *   presenter key goes in the URL as ?presenter_token= (voltApi.presenterStreamUrl),
 *   a name the server's log redaction recognises; never log that URL.
 *   The auth cookies are host-only on the dashboard host, so `withCredentials` does
 *   not carry a token (from https://localhost in the APK it carries nothing).
 *   CORS echoes any origin with credentials, so the APK origin is accepted.
 *
 * The backend keeps ONE presenter emitter per session: a second connection
 * completes the first (LiveSessionService.setPresenterEmitter). Callers must hold
 * exactly one adapter per session for both the waiting room and the live view.
 *
 * Kept behind this adapter so a fetch-stream reader can be swapped in later. The
 * reconnect / watchdog logic is shared with the web presenter (presenterSseCore.ts).
 *
 * Game Show sessions (game_mode GAME_SHOW) also get 'game_answer_count' ({slide_id,
 * answered, players}: handlers.onGameAnswerCount) and answer_open_at / game_phase /
 * serverTime on the initial state. gameFactFromState / gameFactFromSession turn those, and
 * the start / move / resume DTOs, into timing facts for the Game Show stage.
 */
import {
    createPresenterSse,
    type PresenterGameAnswerCount,
    type PresenterSseConnection,
    type PresenterSseHandlers as CoreHandlers,
    type PresenterSseStatus,
} from '@/components/common/slides/utils/presenterSseCore';
import { isStreamKeyRefused, presenterStreamUrl } from './voltApi';
import type { VoltLiveSession, VoltParticipant, VoltPresenterState } from './types';

export type { PresenterGameAnswerCount, PresenterSseConnection, PresenterSseStatus };

/**
 * One server fact about the current slide of a Game Show session (from the presenter
 * stream, a start / move response or the resume read). The stage keeps only facts newer
 * than its last slide change and about the slide on screen.
 */
export interface PanelGameFact {
    /** Server slide index the fact describes. */
    currentSlideIndex: number | null;
    answerOpenAt: number | null;
    /** Equals answer_open_at on a Game Show question slide. */
    slideStartTimestamp: number | null;
    gamePhase: string | null;
    serverTime: number | null;
    /** Local Date.now() when the fact arrived. */
    receivedAt: number;
}

const num = (value: unknown): number | null =>
    typeof value === 'number' && Number.isFinite(value) ? value : null;

/** Only Game Show sessions put game keys on the presenter state; null otherwise. */
export function gameFactFromState(
    state: VoltPresenterState,
    receivedAt: number = Date.now()
): PanelGameFact | null {
    if (state.game_phase === undefined && state.answer_open_at === undefined) return null;
    return {
        currentSlideIndex: num(state.currentSlideIndex),
        answerOpenAt: num(state.answer_open_at),
        slideStartTimestamp: num(state.slideStartTimestamp),
        gamePhase: typeof state.game_phase === 'string' ? state.game_phase : null,
        serverTime: num(state.serverTime),
        receivedAt,
    };
}

/**
 * A LiveSessionDto (create / start / move, or the learner view on resume, which has no
 * answer_open_at / game_phase) as a fact. Null for a Classic session.
 */
export function gameFactFromSession(
    session: VoltLiveSession | null | undefined,
    receivedAt: number = Date.now()
): PanelGameFact | null {
    if (!session || session.game_mode !== 'GAME_SHOW') return null;
    return {
        currentSlideIndex: num(session.current_slide_index),
        answerOpenAt: num(session.answer_open_at),
        slideStartTimestamp: num(session.slide_start_timestamp),
        gamePhase: typeof session.game_phase === 'string' ? session.game_phase : null,
        serverTime: num(session.server_time),
        receivedAt,
    };
}

export type PresenterSseHandlers = CoreHandlers<VoltParticipant, VoltPresenterState>;

/** The connection logic lives in presenterSseCore (shared with the web presenter). */
export function openPresenterSse(
    sessionId: string,
    handlers: PresenterSseHandlers
): PresenterSseConnection {
    return createPresenterSse<VoltParticipant, VoltPresenterState>(sessionId, handlers, {
        streamUrl: presenterStreamUrl,
        isStreamKeyRefused,
        logTag: '[panel/volt]',
    });
}
