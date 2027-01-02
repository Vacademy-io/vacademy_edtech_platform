// src/services/engageApi.ts
import axios from 'axios';
import { type SessionDetailsResponse, type JoinSessionPayload, isSessionEnded } from '@/types';
import { BASE_URL } from '@/config/baseUrl';

const API_BASE_URL = `${BASE_URL}/community-service/engage/learner`;

export const USERNAME_MAX_LENGTH = 60;

/**
 * Server errors come back as ErrorInfo { url, ex, responseCode, date }.
 * Show `ex`, then `message`, then the given fallback.
 */
export const extractServerError = (body: unknown, fallback: string): string => {
    if (body && typeof body === 'object') {
        const { ex, message } = body as { ex?: unknown; message?: unknown };
        if (typeof ex === 'string' && ex.trim()) return ex.trim();
        if (typeof message === 'string' && message.trim()) return message.trim();
    }
    return fallback;
};

/** Read the error text from a failed fetch() response. */
export const readErrorMessage = async (response: Response, fallback: string): Promise<string> => {
    try {
        return extractServerError(await response.json(), fallback);
    } catch {
        return fallback;
    }
};

/** Server time minus local time, from a server epoch-millis value (0 when unknown). */
export const computeClockOffset = (serverTime: number | null | undefined): number =>
    typeof serverTime === 'number' && serverTime > 0 ? serverTime - Date.now() : 0;

// ----- Participant token (rejoin as the same person after a refresh or in a reopened tab) -----

const TOKEN_KEY_PREFIX = 'engage_participant_token';
const TOKEN_MAX_AGE_MS = 24 * 60 * 60 * 1000;

const tokenKey = (inviteCode: string, username: string) =>
    `${TOKEN_KEY_PREFIX}:${inviteCode.trim().toUpperCase()}:${username.trim().toLowerCase()}`;

export const getStoredParticipantToken = (inviteCode: string, username: string): string | undefined => {
    try {
        const raw = localStorage.getItem(tokenKey(inviteCode, username));
        if (!raw) return undefined;
        const parsed = JSON.parse(raw) as { token?: string; savedAt?: number };
        if (!parsed.token || !parsed.savedAt || Date.now() - parsed.savedAt > TOKEN_MAX_AGE_MS) {
            localStorage.removeItem(tokenKey(inviteCode, username));
            return undefined;
        }
        return parsed.token;
    } catch {
        return undefined;
    }
};

export const storeParticipantToken = (inviteCode: string, username: string, token: string) => {
    try {
        localStorage.setItem(tokenKey(inviteCode, username), JSON.stringify({ token, savedAt: Date.now() }));
    } catch {
        // Storage full or blocked: the learner can still play, only a later rejoin needs a new name.
    }
};

// ----- API calls -----

/** How a session looks before joining (game mode + theme only). Any failure = plain join page. */
export const fetchSessionLook = async (inviteCode: string): Promise<{ gameShow: boolean; themeId: string | null }> => {
    try {
        const response = await axios.get<{ game_mode?: string; theme_id?: string | null }>(
            `${API_BASE_URL}/session-look/${encodeURIComponent(inviteCode.trim())}`,
            { timeout: 6000 }
        );
        const gameShow = (response.data?.game_mode ?? '').toUpperCase() === 'GAME_SHOW';
        return { gameShow, themeId: gameShow && typeof response.data?.theme_id === 'string' ? response.data.theme_id : null };
    } catch {
        return { gameShow: false, themeId: null };
    }
};

export const getSessionDetails = async (
    inviteCode: string,
    payload: JoinSessionPayload
): Promise<SessionDetailsResponse> => {
    try {
        const response = await axios.post<SessionDetailsResponse>(
            `${API_BASE_URL}/get-details/${inviteCode}`,
            payload,
            { headers: { 'Content-Type': 'application/json' } }
        );
        return response.data;
    } catch (error) {
        if (axios.isAxiosError(error) && error.response) {
            throw new Error(extractServerError(error.response.data, 'Could not join the session. Please check the code and try again.'));
        }
        throw new Error('Could not reach the server. Please check your connection and try again.');
    }
};

export type UpdatedDetailsResult =
    | { kind: 'ok'; data: SessionDetailsResponse; clockOffsetMs: number }
    | { kind: 'ended'; data: Partial<SessionDetailsResponse> | null; clockOffsetMs: number }
    | { kind: 'failed' };

const ENDED_ERROR_PATTERN = /not found|finished/i;

/**
 * GET get-updated-details. A FINISHED/ENDED/CANCELLED status, or a "Session not found" /
 * "finished" error, means the session is over.
 */
export const fetchUpdatedDetails = async (sessionId: string): Promise<UpdatedDetailsResult> => {
    try {
        const response = await fetch(`${API_BASE_URL}/get-updated-details/${sessionId}`);
        if (!response.ok) {
            const message = await readErrorMessage(response, '');
            if (ENDED_ERROR_PATTERN.test(message)) return { kind: 'ended', data: null, clockOffsetMs: 0 };
            return { kind: 'failed' };
        }
        const data = (await response.json()) as SessionDetailsResponse;
        const clockOffsetMs = computeClockOffset(data.server_time);
        if (isSessionEnded(data.session_status)) return { kind: 'ended', data, clockOffsetMs };
        if (!data.slides || !Array.isArray(data.slides.added_slides)) return { kind: 'failed' };
        return { kind: 'ok', data, clockOffsetMs };
    } catch {
        return { kind: 'failed' };
    }
};

/**
 * Lay fresh server details over what we already have. Fields the server left out (for example the
 * slides of a FINISHED session that is no longer in memory) keep their previous values.
 */
export const mergeSessionDetails = (
    base: SessionDetailsResponse,
    fresh: Partial<SessionDetailsResponse> | null | undefined
): SessionDetailsResponse => {
    if (!fresh) return base;
    const merged: SessionDetailsResponse = { ...base };
    (Object.keys(fresh) as Array<keyof SessionDetailsResponse>).forEach((key) => {
        const value = fresh[key];
        if (value !== undefined && value !== null) (merged as any)[key] = value;
    });
    if (!fresh.slides || !Array.isArray(fresh.slides.added_slides)) merged.slides = base.slides;
    // A null slide start is meaningful (no timed slide), so copy it through when the server sent the key
    if (fresh.slides && 'slide_start_timestamp' in fresh) merged.slide_start_timestamp = fresh.slide_start_timestamp ?? null;
    return merged;
};

// Note: Quiz answer submission is handled directly in QuizInteraction.tsx via fetch()
// using the endpoint: POST /community-service/engage/learner/{sessionId}/slide/{slideId}/respond
