import { API_COPIES_BASE_URL } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';

/** One copy the institute's own system sent and checked through the public API. */
export interface ApiCopy {
    attempt_id: string;
    candidate_name: string | null;
    roll_number: string | null;
    external_id: string | null;
    /** queued | processing | reading | grading | graded | partially_graded | failed | cancelled */
    status: string;
    pages: number | null;
    /** Null until the copy is checked. */
    marks: number | null;
    max_marks: number | null;
    needs_review: boolean;
    checked_copy_available: boolean;
    submitted_at: string | null;
    graded_at: string | null;
    error_message: string | null;
    /** Always "API": these copies are not made in the app. */
    source: string;
}

export const API_COPIES_KEY = 'EVALEZY_API_COPIES';

export const listApiCopies = async (
    assessmentId: string,
    instituteId: string
): Promise<ApiCopy[]> => {
    const response = await authenticatedAxiosInstance({
        method: 'GET',
        url: `${API_COPIES_BASE_URL}/list`,
        params: { assessmentId, instituteId },
    });
    return response.data ?? [];
};

/** A short signed link to the checked copy; the private store has no public URL. */
export const getApiCopyLink = async (attemptId: string, instituteId: string): Promise<string> => {
    const response = await authenticatedAxiosInstance({
        method: 'GET',
        url: `${API_COPIES_BASE_URL}/${attemptId}/checked-copy-link`,
        params: { instituteId },
    });
    return response.data?.url as string;
};

const FAILED = new Set(['failed', 'cancelled']);
const DONE = new Set(['graded', 'partially_graded']);

/** Chip colour for a status: done = success, failed/cancelled = danger, anything running = info. */
export const statusTone = (status: string): 'SUCCESS' | 'DANGER' | 'WARNING' | 'INFO' => {
    if (DONE.has(status)) return status === 'partially_graded' ? 'WARNING' : 'SUCCESS';
    if (FAILED.has(status)) return 'DANGER';
    return 'INFO';
};

/** True while any copy is still being checked, so the list keeps refreshing. */
export const anyRunning = (copies: ApiCopy[]): boolean =>
    copies.some((c) => !DONE.has(c.status) && !FAILED.has(c.status));

const STATUSES = [
    'queued',
    'processing',
    'reading',
    'grading',
    'graded',
    'partially_graded',
    'failed',
    'cancelled',
];

/** A status the screen has a label for; anything new falls back to "processing". */
export const knownStatus = (status: string): string =>
    STATUSES.includes(status) ? status : 'processing';

/** Marks as "23 / 40", or just "23" when the paper total is unknown; null before it is checked. */
export const marksText = (copy: ApiCopy): { marks: string; max: string | null } | null => {
    if (copy.marks == null) return null;
    const fmt = (n: number) => String(Math.round(n * 100) / 100);
    return { marks: fmt(copy.marks), max: copy.max_marks != null ? fmt(copy.max_marks) : null };
};
