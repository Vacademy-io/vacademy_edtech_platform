import { useQuery } from '@tanstack/react-query';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { listSitePlans } from '../-services/site-plan-service';

/** The institute's plot layouts; most institutes have none, and then nothing about them is shown. */
export const useSitePlans = () => {
    const instituteId = getCurrentInstituteId();
    return useQuery({
        queryKey: ['site-plans', instituteId],
        queryFn: () => listSitePlans(instituteId!),
        enabled: !!instituteId,
        staleTime: 5 * 60_000,
        retry: false,
    });
};
