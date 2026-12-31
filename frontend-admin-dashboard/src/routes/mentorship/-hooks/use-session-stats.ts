import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { getRolesForCurrentInstitute } from '@/lib/auth/instituteUtils';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { MENTORSHIP_SESSION_STATS } from '@/constants/urls';

interface SessionStats {
    today: number;
    upcoming: number;
    completed: number;
    cancelled: number;
    no_show: number;
    awaiting_review: number;
}

/**
 * Mentorship sessions counted by stage, keyed like the filters of the sessions list. The endpoint
 * answers admins only, so nobody else asks for it; they see the tabs without numbers.
 */
export function useSessionStats(
    instituteId: string | null | undefined
): Partial<Record<string, number>> | undefined {
    const isAdmin = useMemo(() => getRolesForCurrentInstitute().includes('ADMIN'), []);
    const { data } = useQuery({
        queryKey: ['mentorship-session-stats', instituteId],
        queryFn: async () =>
            (
                await authenticatedAxiosInstance.get<SessionStats>(MENTORSHIP_SESSION_STATS, {
                    params: { instituteId },
                })
            ).data,
        enabled: isAdmin && !!instituteId,
        staleTime: 5 * 60 * 1000,
        refetchOnWindowFocus: false,
    });
    return useMemo(
        () =>
            data && {
                UPCOMING: data.upcoming,
                AWAITING_REVIEW: data.awaiting_review,
                COMPLETED: data.completed,
                NO_SHOW: data.no_show,
                CANCELLED: data.cancelled,
            },
        [data]
    );
}
