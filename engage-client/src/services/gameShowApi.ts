// src/services/gameShowApi.ts
// Learner calls added for Game Show + avatars (contract §1.10). Avatar calls work in CLASSIC too.
import axios from 'axios';
import { BASE_URL } from '@/config/baseUrl';
import { extractServerError, readErrorMessage } from '@/services/engageApi';
import type { LearnerLeaderboardEntry } from '@/types';

const LEARNER_BASE_URL = `${BASE_URL}/community-service/engage/learner`;
const OFFLINE = 'Could not reach the server. Please check your connection and try again.';

/** URL of a stored photo avatar (img_…); used as GameAvatarView imageUrl. */
export const avatarImageUrl = (sessionId: string) => (avatarId: string): string =>
    `${LEARNER_BASE_URL}/${encodeURIComponent(sessionId)}/avatar-image/${encodeURIComponent(avatarId)}`;

/** Built-in avatar ("tiger" / "tiger.sky"). Resolves to the stored avatar id; rejects with the server text. */
export const updateAvatar = async (
    sessionId: string,
    username: string,
    participantToken: string | null,
    avatar: string
): Promise<string> => {
    let response: Response;
    try {
        response = await fetch(`${LEARNER_BASE_URL}/${sessionId}/avatar`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ username, participant_token: participantToken, avatar }),
        });
    } catch {
        throw new Error(OFFLINE);
    }
    if (!response.ok) throw new Error(await readErrorMessage(response, 'Could not change your avatar. Please try again.'));
    const body = (await response.json().catch(() => null)) as { avatar?: string } | null;
    return body?.avatar || avatar;
};

/** Photo avatar as a data URL (prepareAvatarImage). onProgress gets 0..100. Resolves to the new img_ id. */
export const uploadAvatarImage = async (
    sessionId: string,
    username: string,
    participantToken: string | null,
    dataUrl: string,
    onProgress?: (percent: number) => void
): Promise<string> => {
    try {
        const response = await axios.post<{ avatar?: string }>(
            `${LEARNER_BASE_URL}/${sessionId}/avatar-image`,
            { username, participant_token: participantToken, image: dataUrl },
            {
                headers: { 'Content-Type': 'application/json' },
                timeout: 30000,
                onUploadProgress: (e) => {
                    if (onProgress && e.total) onProgress(Math.min(100, Math.round((e.loaded / e.total) * 100)));
                },
            }
        );
        if (!response.data?.avatar) throw new Error('Could not save your photo. Please try again.');
        return response.data.avatar;
    } catch (error) {
        if (axios.isAxiosError(error)) {
            if (error.response) throw new Error(extractServerError(error.response.data, 'Could not save your photo. Please try again.'));
            throw new Error(OFFLINE);
        }
        throw error instanceof Error ? error : new Error('Could not save your photo. Please try again.');
    }
};

export type GameRespondResult = { ok: true } | { ok: false; message: string; offline?: boolean };

/** Same request as the classic quiz (QuizInteraction), with the error text returned instead of toasted. */
export const submitGameResponse = async (
    sessionId: string,
    slideId: string,
    body: {
        username: string;
        participant_token: string | null;
        time_to_response_millis: number;
        response_type: string;
        selected_option_ids: string[] | null;
        text_answer: string | null;
    }
): Promise<GameRespondResult> => {
    try {
        const response = await fetch(`${LEARNER_BASE_URL}/${sessionId}/slide/${slideId}/respond`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(body),
        });
        if (response.ok) return { ok: true };
        return { ok: false, message: await readErrorMessage(response, 'Could not send your answer. Please try again.') };
    } catch {
        return { ok: false, message: 'Could not send your answer. Check your connection and tap again.', offline: true };
    }
};

export type LeaderboardResult = { ok: true; entries: LearnerLeaderboardEntry[] } | { ok: false; message: string };

/** Learner leaderboard (only after the session ends, and only when results are shared). */
export const fetchLearnerLeaderboard = async (sessionId: string, signal?: AbortSignal): Promise<LeaderboardResult> => {
    try {
        const response = await fetch(`${LEARNER_BASE_URL}/${sessionId}/leaderboard`, { signal });
        if (!response.ok) return { ok: false, message: await readErrorMessage(response, 'Could not load the results.') };
        const data = (await response.json()) as unknown;
        return { ok: true, entries: Array.isArray(data) ? (data as LearnerLeaderboardEntry[]) : [] };
    } catch {
        return { ok: false, message: 'Could not load the results. Please check your connection.' };
    }
};
