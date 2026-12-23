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
 */
import {
    createPresenterSse,
    type PresenterSseConnection,
    type PresenterSseHandlers as CoreHandlers,
    type PresenterSseStatus,
} from '@/components/common/slides/utils/presenterSseCore';
import { isStreamKeyRefused, presenterStreamUrl } from './voltApi';
import type { VoltParticipant, VoltPresenterState } from './types';

export type { PresenterSseConnection, PresenterSseStatus };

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
