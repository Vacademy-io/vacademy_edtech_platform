import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { isAxiosError } from 'axios';
import { BASE_URL } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';

/**
 * The institute's year, worked out once outside the app and only read here. The words come
 * with the numbers, in English. Shapes mirror the backend's snake_case JSON
 * (admin_core_service features/year_review).
 */
export type DataPoint = [label: string, value: number];

export interface ReviewChart {
    kind: 'columns' | 'bars';
    title: string;
    note?: string;
    /** What is counted, for the tooltip: "students". */
    unit?: string;
    data: DataPoint[];
    /** Labels whose value is written on the chart, besides the highest. */
    mark?: string[];
}

export interface InstituteReview {
    /** "1 January to 28 December" */
    period: string;
    hero: { value: string; title: string; text: string };
    tiles: { value: string; label: string }[];
    sections: { title: string; text: string; charts: ReviewChart[] }[];
    opportunity: { value: string; title: string; text: string };
    next: { title: string; text: string }[];
    /** The monthly numbers: every series has the same months. */
    table: { title: string; data: DataPoint[] }[];
    note: string;
}

/** The institute's own look, the same one its learners see. */
export interface ReviewTheme {
    name: string;
    logo_file_id?: string | null;
    logo_bare?: boolean | null;
    bg: string;
    fg: string;
    alt: string;
    alt_fg: string;
    dot: string;
    chart: string;
}

export interface LearnerStoriesInfo {
    on: boolean;
    from?: string | null;
    until?: string | null;
    closing_message?: string | null;
    stories: number;
    opened: number;
    /** One learner's numbers, without the name. */
    sample?: { days: number; months: number[]; activity?: 'dance' | 'app' | null } | null;
    theme: ReviewTheme;
}

interface YearReviewResponse {
    available: boolean;
    year: number;
    review: InstituteReview;
    learners: LearnerStoriesInfo;
}

export interface YearReview extends YearReviewResponse {
    /** Whose review it is: changes go to this institute, whatever is chosen by then. */
    instituteId: string;
}

/** Only what is sent is changed; an empty message goes back to the app's own. */
export interface LearnerStoriesChanges {
    on?: boolean;
    closing_message?: string;
}

export const CLOSING_MESSAGE_MAX = 240;

const url = (instituteId: string) =>
    `${BASE_URL}/admin-core-service/year-review/v1/institutes/${instituteId}`;
const queryKey = (instituteId?: string) => ['year-review', instituteId];
/** The institute is chosen per browser, so another tab may have changed it since. */
const asInstitute = (instituteId: string) => ({ headers: { clientId: instituteId } });

/** The review of the institute the page was opened for; null when this person has none to see. */
export function useYearReview(enabled = true) {
    const [instituteId] = useState(getCurrentInstituteId);
    return useQuery({
        queryKey: queryKey(instituteId),
        enabled: enabled && Boolean(instituteId),
        queryFn: async (): Promise<YearReview | null> => {
            if (!instituteId) return null;
            try {
                const { data } = await authenticatedAxiosInstance.get<YearReviewResponse>(
                    url(instituteId),
                    asInstitute(instituteId)
                );
                return data?.available ? { ...data, instituteId } : null;
            } catch (error) {
                // Not theirs to see, or a server that does not know reviews yet.
                const status = isAxiosError(error) ? error.response?.status : undefined;
                if (status === 403 || status === 404) return null;
                throw error;
            }
        },
        staleTime: 5 * 60_000,
        retry: false,
    });
}

export function useSaveLearnerStories(instituteId: string) {
    const queryClient = useQueryClient();
    return useMutation({
        mutationFn: async (changes: LearnerStoriesChanges): Promise<YearReview> => {
            const { data } = await authenticatedAxiosInstance.put<YearReviewResponse>(
                `${url(instituteId)}/learners`,
                changes,
                asInstitute(instituteId)
            );
            if (!data?.available) throw new Error('The review was withdrawn, nothing was saved');
            return { ...data, instituteId };
        },
        onSuccess: (saved) => queryClient.setQueryData(queryKey(instituteId), saved),
        onError: () => queryClient.invalidateQueries({ queryKey: queryKey(instituteId) }),
    });
}

/** The review is written in English, so its numbers and dates are too: "18 May", not "May 18". */
const LOCALE = 'en-IN';
const numbers = new Intl.NumberFormat(LOCALE);
const days = new Intl.DateTimeFormat(LOCALE, { day: 'numeric', month: 'long' });

export const formatCount = (value: number) => numbers.format(value);
export const formatDay = (value: string | number) => days.format(new Date(value));
