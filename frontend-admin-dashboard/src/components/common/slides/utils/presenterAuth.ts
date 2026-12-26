/**
 * Presenter key + resumable live session for the web presenter (same model as the
 * classroom panel, panel/volt/voltApi.ts and activeSession.ts).
 *
 * Sessions are created with POST /engage/admin/v2/create, which returns a presenter key.
 * Every presenter call on the session sends it as the X-Presenter-Token header (added
 * here by one axios interceptor, so the overlay, leaderboard and CSV calls get it too);
 * the presenter stream sends it as ?presenter_token= because EventSource cannot set
 * headers. Both names contain "token", so the server's log redaction drops them. Do not
 * log the key or the stream URL.
 *
 * Keys are kept in localStorage per session (so a refresh can resume, and Session
 * history can still open results); sign-out wipes localStorage.
 */
import axios from 'axios';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';

export const PRESENTER_KEY_HEADER = 'X-Presenter-Token';
const PRESENTER_KEY_PARAM = 'presenter_token';

export const ENGAGE_ADMIN_URL = `${BASE_URL}/community-service/engage/admin`;
const ENGAGE_LEARNER_URL = `${BASE_URL}/community-service/engage/learner`;
export const CREATE_SESSION_V2_URL = `${ENGAGE_ADMIN_URL}/v2/create`;
export const FINISH_SEND_NOTIFICATIONS_URL = `${ENGAGE_ADMIN_URL}/finish-send-notifications`;

const KEYS_STORAGE = 'volt_presenter_keys';
const ACTIVE_STORAGE = 'volt_web_active_sessions';
const MAX_KEYS = 50;
const KEY_TTL_MS = 30 * 24 * 60 * 60 * 1000;

// ----------------------------------------------------------------- storage ---

function readJson<T>(key: string): T | null {
    if (typeof window === 'undefined') return null;
    try {
        const raw = window.localStorage.getItem(key);
        return raw ? (JSON.parse(raw) as T) : null;
    } catch {
        return null;
    }
}

function writeJson(key: string, value: unknown): void {
    if (typeof window === 'undefined') return;
    try {
        window.localStorage.setItem(key, JSON.stringify(value));
    } catch (error) {
        console.error('[volt] could not store presenter data', error);
    }
}

// ------------------------------------------------------------ presenter key ---

type KeyMap = Record<string, { key: string; savedAt: number }>;

function readKeys(): KeyMap {
    const map = readJson<KeyMap>(KEYS_STORAGE);
    return map && typeof map === 'object' ? map : {};
}

export function rememberPresenterKey(sessionId: string, key: string | null | undefined): void {
    if (!sessionId || !key) return;
    const now = Date.now();
    const entries = Object.entries(readKeys()).filter(
        ([id, entry]) => id !== sessionId && entry && now - entry.savedAt < KEY_TTL_MS
    );
    entries.sort((a, b) => b[1].savedAt - a[1].savedAt);
    const next: KeyMap = { [sessionId]: { key, savedAt: now } };
    entries.slice(0, MAX_KEYS - 1).forEach(([id, entry]) => {
        next[id] = entry;
    });
    writeJson(KEYS_STORAGE, next);
}

export function getPresenterKey(sessionId: string | null | undefined): string | null {
    if (!sessionId) return null;
    const entry = readKeys()[sessionId];
    return entry && typeof entry.key === 'string' ? entry.key : null;
}

export function presenterHeaders(sessionId: string | null | undefined): Record<string, string> {
    const key = getPresenterKey(sessionId);
    return key ? { [PRESENTER_KEY_HEADER]: key } : {};
}

/** Presenter stream URL with the key in its query (never log it). */
export function presenterStreamUrl(sessionId: string): string {
    const key = getPresenterKey(sessionId);
    const base = `${ENGAGE_ADMIN_URL}/${encodeURIComponent(sessionId)}`;
    return key ? `${base}?${PRESENTER_KEY_PARAM}=${encodeURIComponent(key)}` : base;
}

/** The server turned the presenter key down (wrong, or not sent). Retrying cannot help. */
export function isPresenterKeyRefused(error: unknown): boolean {
    if (!axios.isAxiosError(error) || error.response?.status !== 403) return false;
    return (error.response.data as { code?: unknown } | undefined)?.code === 'FORBIDDEN';
}

/** EventSource hides the status of a failed stream, so ask a read gated the same way. */
export async function isStreamKeyRefused(sessionId: string): Promise<boolean> {
    try {
        await authenticatedAxiosInstance.get(
            `${ENGAGE_ADMIN_URL}/${encodeURIComponent(sessionId)}/leaderboard`
        );
        return false;
    } catch (error) {
        return isPresenterKeyRefused(error);
    }
}

/** Session id a presenter call is about, from its path, query or body. */
const READ_PATH = /^\/([^/?#]+)\/(?:leaderboard(?:\/csv)?|slide\/[^/?#]+\/responses)(?:[?#]|$)/;
const BODY_PATHS = ['/start', '/move', '/finish', '/finish-send-notifications'];

function sessionIdOfCall(url: string, data: unknown, params: unknown): string | null {
    const rest = url.slice(ENGAGE_ADMIN_URL.length);
    const read = READ_PATH.exec(rest);
    if (read && read[1]) {
        try {
            return decodeURIComponent(read[1]);
        } catch {
            return read[1];
        }
    }
    const path = rest.split(/[?#]/)[0] || '';
    if (path === '/add-slide-in-session') {
        const fromParams = (params as { sessionId?: unknown } | undefined)?.sessionId;
        if (typeof fromParams === 'string') return fromParams;
        const query = rest.split('?')[1];
        return query ? new URLSearchParams(query).get('sessionId') : null;
    }
    if (BODY_PATHS.includes(path)) {
        let body = data as { session_id?: unknown } | string | undefined;
        if (typeof body === 'string') {
            try {
                body = JSON.parse(body) as { session_id?: unknown };
            } catch {
                return null;
            }
        }
        const id = (body as { session_id?: unknown } | undefined)?.session_id;
        return typeof id === 'string' ? id : null;
    }
    return null;
}

let interceptorInstalled = false;

/** Adds X-Presenter-Token to every presenter call whose session has a stored key. */
export function installPresenterKeyInterceptor(): void {
    if (interceptorInstalled) return;
    interceptorInstalled = true;
    authenticatedAxiosInstance.interceptors.request.use((config) => {
        const url = config.url ?? '';
        if (url.indexOf(`${ENGAGE_ADMIN_URL}/`) !== 0) return config;
        const sessionId = sessionIdOfCall(url, config.data, config.params);
        const key = getPresenterKey(sessionId);
        if (key && config.headers) {
            config.headers[PRESENTER_KEY_HEADER] = key;
        }
        return config;
    });
}

installPresenterKeyInterceptor();

// ---------------------------------------------------------------- session ---

export interface CreatedPresenterSession<S> {
    session: S;
    presenterKey: string;
}

/** POST /engage/admin/v2/create; remembers the returned key. */
export async function createPresenterSession<S extends { session_id?: string; invite_code?: string }>(
    payload: Record<string, unknown>
): Promise<CreatedPresenterSession<S>> {
    const response = await authenticatedAxiosInstance.post<{ session: S; presenter_key: string }>(
        CREATE_SESSION_V2_URL,
        payload
    );
    const session = response.data?.session;
    const key = response.data?.presenter_key;
    if (!session?.session_id || !session.invite_code || !key) {
        throw new Error('Invalid response from server.');
    }
    rememberPresenterKey(session.session_id, key);
    return { session, presenterKey: key };
}

/** Current server copy of a session (learner endpoint). FINISHED per contract C8. */
export async function getUpdatedSessionDetails<S>(sessionId: string): Promise<S> {
    const response = await authenticatedAxiosInstance.get<S>(
        `${ENGAGE_LEARNER_URL}/get-updated-details/${encodeURIComponent(sessionId)}`
    );
    return response.data;
}

/** True when the server answered (the session is unknown), false for network errors. */
export function isServerRejection(error: unknown): boolean {
    if (!axios.isAxiosError(error) || !error.response) return false;
    const { status } = error.response;
    return status >= 400 && status !== 401 && status !== 403;
}

/** Best human-readable message for a failed call (ErrorInfo.ex, then message). */
export function engageErrorMessage(error: unknown, fallback: string): string {
    if (isPresenterKeyRefused(error)) {
        return 'This browser can no longer control that live session.';
    }
    if (axios.isAxiosError(error)) {
        const data = error.response?.data as { ex?: string; message?: string } | undefined;
        return data?.ex || data?.message || fallback;
    }
    return error instanceof Error && error.message ? error.message : fallback;
}

// --------------------------------------------------- resumable live session ---

export interface WebActiveSession {
    sessionId: string;
    inviteCode: string;
    presentationId: string;
    status: 'waiting' | 'live';
    createdAt: number;
    showResultsAtLastSlide?: boolean;
    defaultSecondsForQuestion?: number;
    /** The learner view the resume reads carries neither of these presenter-only settings. */
    scoreboardEachQuestion?: boolean;
    leaderboardAutoSeconds?: number;
}

type ActiveMap = Record<string, WebActiveSession>;

function readActiveMap(): ActiveMap {
    const map = readJson<ActiveMap>(ACTIVE_STORAGE);
    return map && typeof map === 'object' ? map : {};
}

export function readActiveSession(presentationId: string): WebActiveSession | null {
    if (!presentationId) return null;
    const record = readActiveMap()[presentationId];
    if (!record || typeof record.sessionId !== 'string' || typeof record.inviteCode !== 'string') {
        return null;
    }
    return record;
}

export function writeActiveSession(record: WebActiveSession): void {
    if (!record.presentationId) return;
    const map = readActiveMap();
    map[record.presentationId] = record;
    writeJson(ACTIVE_STORAGE, map);
}

export function updateActiveSession(
    presentationId: string,
    sessionId: string,
    patch: Partial<Omit<WebActiveSession, 'sessionId' | 'presentationId'>>
): void {
    const current = readActiveSession(presentationId);
    if (!current || current.sessionId !== sessionId) return;
    writeActiveSession({ ...current, ...patch });
}

export function clearActiveSession(presentationId: string, sessionId?: string): void {
    const map = readActiveMap();
    const current = map[presentationId];
    if (!current) return;
    if (sessionId && current.sessionId !== sessionId) return;
    delete map[presentationId];
    writeJson(ACTIVE_STORAGE, map);
}
