import { useQuery } from '@tanstack/react-query';
import axios, { isAxiosError } from 'axios';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { PUBLIC_TRAINING_BASE_URL, TRAINING_VIDEOS_BASE_URL } from '@/constants/urls';

export interface TrainingVideoDto {
    id: string;
    title: string;
    description: string | null;
    fileId: string | null;
    fileUrl: string;
    /** Breadcrumb segments, e.g. ["LMS","Course creation","AI based course"]. */
    modulePath: string[];
    /** Extra search words (synonyms, Hinglish, old names) set from the health dashboard. */
    keywords?: string[];
    /** Step number inside its section; null = unordered. */
    sortOrder?: number | null;
    active: boolean;
    createdAt: string;
    updatedAt: string;
}

/**
 * Active training videos for the Assist Dock "Training" popup. Pass enabled=false until the
 * popup is actually open — same deferral as the roadmap body, since the dock mounts on every
 * admin page and almost nobody opens the popup.
 */
export function useTrainingVideos(enabled = true) {
    return useQuery({
        queryKey: ['training-videos'],
        queryFn: async () =>
            (await authenticatedAxiosInstance.get<TrainingVideoDto[]>(TRAINING_VIDEOS_BASE_URL))
                .data,
        staleTime: 5 * 60 * 1000,
        enabled,
    });
}

/* ---------------- Public /training page (no admin login) ---------------- */

export interface TrainingPass {
    token: string;
    email: string;
    expiresAt: string;
}

const PASS_KEY = 'vacademy_training_pass';

/** The pass saved after a verified code; null when absent or expired. */
export function readTrainingPass(): TrainingPass | null {
    try {
        const pass = JSON.parse(localStorage.getItem(PASS_KEY) ?? 'null') as TrainingPass | null;
        if (!pass?.token || !pass.expiresAt || Date.parse(pass.expiresAt) <= Date.now())
            return null;
        return pass;
    } catch {
        return null;
    }
}

export function saveTrainingPass(pass: TrainingPass | null) {
    try {
        if (pass) localStorage.setItem(PASS_KEY, JSON.stringify(pass));
        else localStorage.removeItem(PASS_KEY);
    } catch {
        // Private mode: the pass then lasts for this visit only.
    }
}

/** The server's own sentence for a failed call, else the fallback. */
export function trainingErrorMessage(error: unknown, fallback: string): string {
    if (isAxiosError(error)) {
        const data = error.response?.data as { ex?: string; message?: string } | undefined;
        const message = data?.ex || data?.message;
        if (typeof message === 'string' && message.trim()) return message;
    }
    return fallback;
}

export async function requestTrainingCode(email: string): Promise<void> {
    await axios.post(`${PUBLIC_TRAINING_BASE_URL}/otp/request`, { email });
}

export async function verifyTrainingCode(email: string, code: string): Promise<TrainingPass> {
    return (
        await axios.post<TrainingPass>(`${PUBLIC_TRAINING_BASE_URL}/otp/verify`, { email, code })
    ).data;
}

/** The videos for a verified visitor. A 401 means the pass is no longer good. */
export function usePublicTrainingVideos(token: string | null) {
    return useQuery({
        queryKey: ['public-training-videos', token],
        queryFn: async () =>
            (
                await axios.get<TrainingVideoDto[]>(`${PUBLIC_TRAINING_BASE_URL}/videos`, {
                    headers: { 'X-Training-Token': token ?? '' },
                })
            ).data,
        enabled: !!token,
        staleTime: 5 * 60 * 1000,
        retry: (count, error) =>
            !(isAxiosError(error) && error.response?.status === 401) && count < 2,
    });
}
