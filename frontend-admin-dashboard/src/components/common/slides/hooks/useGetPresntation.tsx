/* eslint-disable */
// @ts-nocheck
import { GET_BATCH_LIST, GET_PRESENTATION_LIST } from "@/constants/urls";
import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { useQuery } from "@tanstack/react-query";
import { Presentation } from "../types";


export const fetchPresntation = async () => {
    const INSTITUTE_ID = getCurrentInstituteId();


    const response = await authenticatedAxiosInstance.get(GET_PRESENTATION_LIST, {
        params: {
            instituteId: INSTITUTE_ID,
        },
    });

    return response.data;
};

export const useGetPresntation = () => {
    return useQuery<Presentation[] | null>({
        queryKey: ["GET_PRESENTATIONS"],
        queryFn: async () => {
            const response = await fetchPresntation();
            return response;
        },
        staleTime: 0,
        refetchOnWindowFocus: false,
    });
};

