import { useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';

/*
 * The Engagement Dashboard's Held back view.
 * Contract: GET /admin-core-service/v1/engagement/reports/held-back?instituteId=
 * Every lead an engine is not contacting right now, why, and when it is contacted next. Admins only.
 * Reasons are plain strings at runtime, so a newer backend's reason shows by its name.
 */

export const ENGAGEMENT_HELD_BACK = `${BASE_URL}/admin-core-service/v1/engagement/reports/held-back`;

/** HELD: the engine waits. CALL_WAITING: the call queue holds an engine call. CALL_SKIPPED: dropped. */
export type HeldBackKind = 'HELD' | 'CALL_WAITING' | 'CALL_SKIPPED';

export interface HeldBackRow {
    kind: HeldBackKind | string;
    reason: string;
    detail: string | null;
    engineId: string | null;
    engineName: string | null;
    leadRowId: string | null;
    leadUserId: string | null;
    name: string | null;
    contact: string | null;
    nextAt: string | null;
    since: string | null;
}

export interface HeldBack {
    generatedAt: string;
    counts: Record<string, number>;
    rows: HeldBackRow[];
    truncated: boolean;
}

export async function fetchHeldBack(instituteId: string): Promise<HeldBack> {
    const { data } = await authenticatedAxiosInstance.get<HeldBack>(ENGAGEMENT_HELD_BACK, {
        params: { instituteId },
    });
    return data;
}

export function useHeldBack(instituteId: string, enabled = true) {
    return useQuery({
        queryKey: ['engagement-held-back', instituteId],
        queryFn: () => fetchHeldBack(instituteId),
        enabled: enabled && !!instituteId,
        staleTime: 60 * 1000,
        refetchOnWindowFocus: false,
    });
}
