import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import {
    createSurvey,
    deleteSurvey,
    getSurvey,
    getSurveyResults,
    listSurveys,
    setSurveyStatus,
    updateSurvey,
} from '../-services/survey-service';
import type { Survey, SurveyStatus } from '../-types/survey-types';

const LIST_KEY = 'surveys';

export const useSurveyList = () => {
    const instituteId = getCurrentInstituteId() || '';
    return useQuery({
        queryKey: [LIST_KEY, instituteId],
        queryFn: () => listSurveys(instituteId),
        enabled: !!instituteId,
        staleTime: 30 * 1000,
    });
};

export const useSurvey = (surveyId: string | undefined) => {
    const instituteId = getCurrentInstituteId() || '';
    return useQuery({
        queryKey: [LIST_KEY, instituteId, 'one', surveyId],
        queryFn: () => getSurvey(instituteId, surveyId as string),
        enabled: !!instituteId && !!surveyId,
        // The builder owns a draft copy; refetching under it would be noise.
        refetchOnWindowFocus: false,
        staleTime: 0,
    });
};

export const useSurveyResults = (surveyId: string | undefined) => {
    const instituteId = getCurrentInstituteId() || '';
    return useQuery({
        queryKey: [LIST_KEY, instituteId, 'results', surveyId],
        queryFn: () => getSurveyResults(instituteId, surveyId as string),
        enabled: !!instituteId && !!surveyId,
        staleTime: 15 * 1000,
    });
};

/** Create (no id) or save (with id) in one call, so the builder has one save path. */
export const useSaveSurvey = () => {
    const queryClient = useQueryClient();
    return useMutation({
        mutationFn: ({ surveyId, body }: { surveyId?: string; body: Survey }) => {
            const instituteId = getCurrentInstituteId() || '';
            return surveyId
                ? updateSurvey(instituteId, surveyId, body)
                : createSurvey(instituteId, body);
        },
        onSuccess: () => queryClient.invalidateQueries({ queryKey: [LIST_KEY] }),
    });
};

export const useSetSurveyStatus = () => {
    const queryClient = useQueryClient();
    return useMutation({
        mutationFn: ({ surveyId, status }: { surveyId: string; status: SurveyStatus }) =>
            setSurveyStatus(getCurrentInstituteId() || '', surveyId, status),
        onSuccess: () => queryClient.invalidateQueries({ queryKey: [LIST_KEY] }),
    });
};

export const useDeleteSurvey = () => {
    const queryClient = useQueryClient();
    return useMutation({
        mutationFn: (surveyId: string) => deleteSurvey(getCurrentInstituteId() || '', surveyId),
        onSuccess: () => queryClient.invalidateQueries({ queryKey: [LIST_KEY] }),
    });
};
