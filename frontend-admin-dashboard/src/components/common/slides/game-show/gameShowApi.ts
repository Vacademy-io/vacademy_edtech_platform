/**
 * Game Show presenter calls (contract §1.4, §1.10). Surface-agnostic: the caller passes its
 * HTTP client (web: authenticatedAxiosInstance, panel: panelApi) and a function returning the
 * presenter-key headers (web: presenterHeaders(sessionId) from ../utils/presenterAuth; panel:
 * its own key store). The key goes in the X-Presenter-Token header on every call. Never log it.
 */
import type {
    GamePhase,
    GamePodiumPayload,
    GameRevealPayload,
    GameSlideResponse,
} from './types';

/** The part of an axios-like client these calls use. */
export interface GameShowHttp {
    post<T = unknown>(
        url: string,
        data?: unknown,
        config?: { headers?: Record<string, string> }
    ): Promise<{ data: T }>;
    get<T = unknown>(url: string, config?: { headers?: Record<string, string> }): Promise<{ data: T }>;
}

export interface GameShowApiOptions {
    /** API root, e.g. BASE_URL from '@/constants/urls'. */
    baseUrl: string;
    sessionId: string;
    http: GameShowHttp;
    /** Presenter-key headers for this session ({ 'X-Presenter-Token': key }). */
    headers?: () => Record<string, string>;
}

export interface GameShowApi {
    readonly sessionId: string;
    /**
     * POST /game/close: closes answers on the current slide (idempotent). With slideId the
     * server refuses when it is no longer on that slide (a close racing a move).
     */
    close(slideId?: string): Promise<{ slide_id: string; game_phase: GamePhase }>;
    /** POST /game/reveal: closes, scores and returns the reveal; repeat calls return the cache. slideId as close. */
    reveal(slideId?: string): Promise<GameRevealPayload>;
    /** POST /game/podium: final standings (idempotent; also works after FINISHED). */
    podium(): Promise<GamePodiumPayload>;
    /** POST /game/theme: switches the theme live for everyone. */
    setTheme(themeId: string): Promise<{ theme_id: string }>;
    /** POST /avatar-reset: moderation, any mode. */
    resetAvatar(username: string): Promise<{ username: string; avatar: string }>;
    /** GET /slide/{slideId}/responses: every attempt (for the word cloud of unscored text answers). */
    slideResponses(slideId: string): Promise<GameSlideResponse[]>;
    /** Open GET URL of a learner photo avatar (no auth needed). */
    avatarImageUrl(avatarId: string): string;
}

export function engageAdminUrl(baseUrl: string): string {
    return `${baseUrl}/community-service/engage/admin`;
}

/** `${BASE_URL}/community-service/engage/learner/{sessionId}/avatar-image/{avatarId}` */
export function gameAvatarImageUrl(baseUrl: string, sessionId: string, avatarId: string): string {
    return `${baseUrl}/community-service/engage/learner/${encodeURIComponent(sessionId)}/avatar-image/${encodeURIComponent(avatarId)}`;
}

export function createGameShowApi(options: GameShowApiOptions): GameShowApi {
    const { baseUrl, sessionId, http } = options;
    const root = `${engageAdminUrl(baseUrl)}/${encodeURIComponent(sessionId)}`;
    const config = () => ({ headers: options.headers ? options.headers() : {} });

    const post = async <T>(path: string, body?: unknown): Promise<T> => {
        const response = await http.post<T>(`${root}${path}`, body ?? {}, config());
        return response.data;
    };

    return {
        sessionId,
        close: (slideId) => post('/game/close', slideId ? { slide_id: slideId } : {}),
        reveal: (slideId) => post('/game/reveal', slideId ? { slide_id: slideId } : {}),
        podium: () => post('/game/podium'),
        setTheme: (themeId) => post('/game/theme', { theme_id: themeId }),
        resetAvatar: (username) => post('/avatar-reset', { username }),
        slideResponses: async (slideId) => {
            const response = await http.get<GameSlideResponse[]>(
                `${root}/slide/${encodeURIComponent(slideId)}/responses`,
                config()
            );
            return Array.isArray(response.data) ? response.data : [];
        },
        avatarImageUrl: (avatarId) => gameAvatarImageUrl(baseUrl, sessionId, avatarId),
    };
}

/** Server error text (ErrorInfo.ex, then message) of an axios-like error, else the fallback. */
export function gameErrorMessage(error: unknown, fallback: string): string {
    const data = (error as { response?: { data?: { ex?: unknown; message?: unknown } } } | null)?.response
        ?.data;
    if (data && typeof data.ex === 'string' && data.ex) return data.ex;
    if (data && typeof data.message === 'string' && data.message) return data.message;
    return fallback;
}
