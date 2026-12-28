import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useCallback, useState } from 'react';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';

/*
 * Stage 7: the Engagement Dashboard's Action Center.
 * Contract: GET /admin-core-service/v1/engagement/reports/action-center?instituteId=&days=1|7|30&fresh=
 * The last 1, 7 or 30 days, each number compared with the same length before it. Admins only.
 * Codes (task kinds, call buckets, health stages, advice keys) are plain strings at runtime, so a
 * newer backend's code shows by its name instead of breaking the page.
 */

export const ENGAGEMENT_ACTION_CENTER = `${BASE_URL}/admin-core-service/v1/engagement/reports/action-center`;

export type ActionCenterDays = 1 | 7 | 30;

export interface ActionCenterCard {
    key: string;
    value: number;
    previous: number;
    parts: Record<string, number>;
    warn: number;
}

export interface ActionCenterTask {
    kind: string;
    leadRowId: string | null;
    leadUserId: string | null;
    leadName: string | null;
    ownerName: string | null;
    channel: string | null;
    detail: string | null;
    since: string | null;
    actionId: string | null;
    engineId: string | null;
}

export interface ActionCenterPipeline {
    booked: number;
    held: number;
    noShow: number;
    cancelled: number;
    positive: number;
    needsTime: number;
    proposal: number;
    notInterested: number;
    won: number;
    resultPending: number;
    noNextStep: number;
}

export interface ActionCenterCallSample {
    leadName: string | null;
    seconds: number | null;
    summary: string | null;
    recordingUrl: string | null;
    at: string | null;
}

export interface ActionCenterCallCause {
    bucket: string;
    count: number;
    share: number;
    samples: ActionCenterCallSample[];
}

export interface ActionCenterHealth {
    stage: string;
    engineId: string | null;
    engineName: string | null;
    reason: string | null;
    since: string | null;
    count: number;
}

export interface ActionCenterAdvice {
    key: string;
    count: number;
    affected: number;
}

export interface ActionCenterPositiveReply {
    actionId: string;
    leadRowId: string | null;
    leadUserId: string | null;
    leadName: string | null;
    channel: string | null;
    label: string | null;
    status: string | null;
    ownerName: string | null;
    at: string | null;
}

export interface ActionCenter {
    days: number;
    from: string;
    to: string;
    timezone: string | null;
    headline: ActionCenterCard[];
    needsYou: ActionCenterTask[];
    demoPipeline: ActionCenterPipeline;
    callCauses: ActionCenterCallCause[];
    health: ActionCenterHealth[];
    recommendations: ActionCenterAdvice[];
    positiveReplies: ActionCenterPositiveReply[];
}

export const actionCenterKey = (instituteId: string, days: ActionCenterDays) =>
    ['engagement-action-center', instituteId, days] as const;

export async function fetchActionCenter(
    instituteId: string,
    days: ActionCenterDays,
    fresh = false
): Promise<ActionCenter> {
    const res = await authenticatedAxiosInstance.get<ActionCenter>(ENGAGEMENT_ACTION_CENTER, {
        params: { instituteId, days, fresh: fresh || undefined },
    });
    return res.data;
}

export function useActionCenter(instituteId: string, days: ActionCenterDays, enabled = true) {
    return useQuery({
        queryKey: actionCenterKey(instituteId, days),
        queryFn: () => fetchActionCenter(instituteId, days),
        enabled: enabled && !!instituteId,
        staleTime: 60 * 1000,
        refetchOnWindowFocus: false,
        placeholderData: (previous) => previous,
    });
}

/** Re-reads the numbers past the server's two-minute cache. */
export function useRefreshActionCenter(instituteId: string, days: ActionCenterDays) {
    const queryClient = useQueryClient();
    const [refreshing, setRefreshing] = useState(false);
    const refresh = useCallback(async () => {
        setRefreshing(true);
        try {
            const data = await fetchActionCenter(instituteId, days, true);
            queryClient.setQueryData(actionCenterKey(instituteId, days), data);
        } finally {
            setRefreshing(false);
        }
    }, [instituteId, days, queryClient]);
    return { refresh, refreshing };
}
