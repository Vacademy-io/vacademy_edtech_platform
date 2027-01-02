import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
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

/** Null: too few to say. The third is what is inside a column, or a remark beside a bar. */
export type ChartPoint = [label: string, value: number | null, extra?: number | string];

export interface ReviewChart {
    kind: 'columns' | 'bars';
    title: string;
    note?: string;
    /** What is counted, for the tooltip: "students". */
    unit?: string;
    data: ChartPoint[];
    /** Labels whose value is written on the chart, besides the highest. */
    mark?: string[];
    /** Names of the rest and of the part, for columns that show a part of each value. */
    legend?: [rest: string, part: string];
    /** The part is something to worry about: missed calls. */
    warn?: boolean;
    percent?: boolean;
    decimals?: number;
    suffix?: string;
}

export interface ReviewTable {
    kind: 'table';
    title: string;
    note?: string;
    head: string[];
    rows: (string | number)[][];
    /** Cells that stand out, as [row, column]. */
    hot?: [row: number, column: number][];
    /** Only this many rows until the reader asks for all. */
    first?: number;
}

export type DetailBlock =
    | ReviewChart
    | ReviewTable
    | { kind: 'pair'; blocks: DetailBlock[] }
    | { kind: 'note'; text: string }
    | { kind: 'alert'; title: string; text: string }
    | { kind: 'list'; items: string[] }
    | {
          kind: 'timeline';
          items: {
              date: string;
              title: string;
              text: string;
              link?: { label: string; url: string };
          }[];
      }
    | { kind: 'plan'; items: { title: string; text: string; value: string; unit: string }[] };

export interface Finding {
    /** The id of the chapter that tells more. */
    chapter: string;
    value: string;
    text: string;
}

export interface Chapter {
    id: string;
    /** The short name, for the list of chapters. */
    nav: string;
    title: string;
    text?: string;
    blocks: DetailBlock[];
}

/** The long version of the review, for the institutes that have one. */
export interface ReviewDetail {
    title: string;
    lead: string;
    attention: Finding[];
    good: Finding[];
    chapters: Chapter[];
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
    /** When present it is shown in place of everything above but the period. */
    detail?: ReviewDetail;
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

export interface YearReview {
    available: boolean;
    year: number;
    review: InstituteReview;
    learners: LearnerStoriesInfo;
}

const url = (instituteId: string) =>
    `${BASE_URL}/admin-core-service/year-review/v1/institutes/${instituteId}`;
const queryKey = (instituteId?: string) => ['year-review', instituteId];
/** The institute is chosen per browser, so another tab may have changed it since. */
const asInstitute = (instituteId: string) => ({ headers: { clientId: instituteId } });

/** The review of the institute the page was opened for; null when this person has none to see. */
/** From this day the 2026 review leaves the bar and the dashboard; its page stays. */
export const REVIEW_LEAVES_APP = new Date(2027, 1, 1);

export function useYearReview(enabled = true) {
    const [instituteId] = useState(getCurrentInstituteId);
    return useQuery({
        queryKey: queryKey(instituteId),
        enabled: enabled && Boolean(instituteId),
        queryFn: async (): Promise<YearReview | null> => {
            if (!instituteId) return null;
            try {
                const { data } = await authenticatedAxiosInstance.get<YearReview>(
                    url(instituteId),
                    asInstitute(instituteId)
                );
                return data?.available ? data : null;
            } catch (error) {
                // Not theirs to see, or a server that does not know reviews yet.
                const status = isAxiosError(error) ? error.response?.status : undefined;
                if (status === 403 || status === 404) return null;
                throw error;
            }
        },
        // The bar sits on every page: an answer is good for a while, and a failed request is
        // not repeated by each page that opens.
        staleTime: 30 * 60_000,
        retry: false,
        retryOnMount: false,
        refetchOnWindowFocus: false,
    });
}

/** The review is written in English, so its numbers and dates are too: "18 May", not "May 18". */
const LOCALE = 'en-IN';
const numbers = new Intl.NumberFormat(LOCALE);
const days = new Intl.DateTimeFormat(LOCALE, { day: 'numeric', month: 'long' });

export const formatCount = (value: number) => numbers.format(value);
export const formatDay = (value: string | number) => days.format(new Date(value));
