/**
 * The first day a learner attends live classes of a batch, when staff set one later than the
 * enrolment. Earlier classes are hidden from the learner; course material is not affected. Part of
 * Settings → Breaks and holds: the same switch gates setting it.
 */
import { useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { CLASS_START_FOR_LEARNER } from '@/constants/urls';

export interface BatchClassStart {
    package_session_id: string;
    batch_label: string;
    /** YYYY-MM-DD; null = classes show from the enrolment. */
    start_date: string | null;
    set_by: string | null;
}

export const CLASS_START_QUERY_KEY = 'class-start';

export const useLearnerClassStarts = (userId: string, instituteId: string, enabled: boolean) =>
    useQuery({
        queryKey: [CLASS_START_QUERY_KEY, userId, instituteId],
        queryFn: async (): Promise<BatchClassStart[]> => {
            const res = await authenticatedAxiosInstance.get(CLASS_START_FOR_LEARNER(userId), {
                params: { instituteId },
            });
            return res.data;
        },
        enabled: enabled && Boolean(userId) && Boolean(instituteId),
        staleTime: 30_000,
    });

/** A null date clears it. */
export const saveClassStart = async (
    instituteId: string,
    userId: string,
    packageSessionId: string,
    startDate: string | null
): Promise<void> => {
    await authenticatedAxiosInstance.put(
        CLASS_START_FOR_LEARNER(userId),
        { package_session_id: packageSessionId, start_date: startDate },
        { params: { instituteId } }
    );
};
