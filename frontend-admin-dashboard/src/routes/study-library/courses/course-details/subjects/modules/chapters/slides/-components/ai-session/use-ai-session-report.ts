import { useQuery } from '@tanstack/react-query';
import { isAxiosError } from 'axios';
import { getAiSessionReport, type AiSessionReport } from '@/services/tutor';

export const aiSessionReportKey = (slideId: string) => ['ai-session-report', slideId] as const;

/**
 * Build status + learner results of one AI session slide. Fetched once on mount (and
 * again after a build); a brand-new slide the AI service has never seen answers 404,
 * which reads as "nothing yet" (null), not as an error.
 */
export function useAiSessionReport(slideId: string) {
    return useQuery<AiSessionReport | null>({
        queryKey: aiSessionReportKey(slideId),
        queryFn: async () => {
            try {
                return await getAiSessionReport(slideId);
            } catch (error) {
                if (isAxiosError(error) && error.response?.status === 404) return null;
                throw error;
            }
        },
        staleTime: 30_000,
        retry: false,
        refetchOnWindowFocus: false,
    });
}
