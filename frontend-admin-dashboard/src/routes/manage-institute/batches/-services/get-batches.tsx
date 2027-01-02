import { GET_BATCH_LIST } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { batchesWithStudents } from '@/routes/manage-institute/batches/-types/manage-batches-types';
import { useQuery } from '@tanstack/react-query';

export const fetchBatches = async ({ sessionId }: { sessionId: string }) => {
    const INSTITUTE_ID = getCurrentInstituteId();
    const response = await authenticatedAxiosInstance.get(GET_BATCH_LIST, {
        params: {
            sessionId: sessionId,
            instituteId: INSTITUTE_ID,
        },
    });
    return response.data;
};

export const useGetBatchesQuery = ({ sessionId }: { sessionId: string }) => {
    return useQuery<batchesWithStudents | null>({
        queryKey: ['GET_BATCHES', sessionId],
        queryFn: async () => {
            const response = fetchBatches({ sessionId: sessionId });
            return response;
        },
        staleTime: 3600000,
        enabled: !!sessionId,
    });
};
