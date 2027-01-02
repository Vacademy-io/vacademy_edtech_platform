import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { GET_SESSION_DETAILS } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';

export const getSessionData = async () => {
    const INSTITUTE_ID = getCurrentInstituteId();
    const response = await authenticatedAxiosInstance.get(GET_SESSION_DETAILS, {
        params: {
            instituteId: INSTITUTE_ID,
        },
    });
    return response.data;
};

export const useSessionData = () => {
    return {
        queryKey: ['GET_SESSION_DATA'],
        queryFn: async () => {
            const data = await getSessionData();
            return data;
        },
        staleTime: 3600000,
    };
};
