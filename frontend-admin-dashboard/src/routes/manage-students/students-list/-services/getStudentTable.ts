import axios from 'axios';
import { useQuery } from '@tanstack/react-query';
import {
    StudentFilterRequest,
    StudentListResponse,
    StudentTable,
} from '@/types/student-table-types';
import {
    GET_STUDENTS,
    GET_STUDENTS_ALL_USER_IDS,
    GET_STUDENTS_BY_USER_IDS,
} from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { useMemo } from 'react';

interface FetchStudentsParams {
    pageNo?: number;
    pageSize?: number;
    filters: StudentFilterRequest;
}

export const fetchStudents = async ({
    pageNo = 0,
    pageSize = 10,
    filters,
}: FetchStudentsParams): Promise<StudentListResponse> => {
    const response = await authenticatedAxiosInstance.post<StudentListResponse>(
        `${GET_STUDENTS}?pageNo=${pageNo}&pageSize=${pageSize}`,
        filters
    );
    return response.data;
};

/** Rows per request when a caller needs every matching learner. The server serves at most 1,000. */
export const ALL_STUDENTS_PAGE_SIZE = 1000;
/** Never less than this between pages, even when the server answers instantly… */
const ALL_STUDENTS_BASE_GAP_MS = 500;
/** …and never more than this, however slow it gets. */
const ALL_STUDENTS_MAX_GAP_MS = 4_000;
/** Runaway-loop guard only (5M rows at 1,000 per page), not a row cap. */
const ALL_STUDENTS_MAX_PAGES = 5000;

const wait = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

/**
 * Every learner matching `filters`, fetched a page at a time — what the CSV export uses.
 *
 * One request for a whole institute (pageSize = total, 63,108 rows) made the server load and
 * serialise everything at once, and the browser gave up before it answered. Pages are sequential,
 * and between them we wait at least as long as the last page took, so a large institute never
 * takes more than about half of the server's attention and everyone else's pages stay quick.
 * Rows are keyed by `id`, so a row that slides across a page boundary mid-run is kept once.
 *
 * Each page re-runs the list's whole filter, sort and count, so "Select all" uses
 * fetchAllMatchingStudents instead. The export stays on pages because, under some filters, the
 * list's rows carry columns (e.g. invite name) the by-id rows do not.
 */
export const fetchAllStudentPages = async (
    filters: StudentFilterRequest,
    onProgress?: (loaded: number, total: number) => void
): Promise<StudentTable[]> => {
    const rows = new Map<string, StudentTable>();
    for (let pageNo = 0; pageNo < ALL_STUDENTS_MAX_PAGES; pageNo++) {
        const startedAt = Date.now();
        const response = await fetchStudents({
            pageNo,
            pageSize: ALL_STUDENTS_PAGE_SIZE,
            filters,
        });
        const content = response.content ?? [];
        for (const row of content) {
            rows.set(row.id, row);
        }
        onProgress?.(rows.size, Math.max(response.total_elements ?? 0, rows.size));
        const lastPage =
            response.last ||
            content.length < ALL_STUDENTS_PAGE_SIZE ||
            (response.total_pages != null && pageNo + 1 >= response.total_pages);
        if (lastPage) break;
        const took = Date.now() - startedAt;
        await wait(Math.min(ALL_STUDENTS_MAX_GAP_MS, Math.max(ALL_STUDENTS_BASE_GAP_MS, took)));
    }
    return Array.from(rows.values());
};

/** Learners per request when "Select all" fetches rows by id. */
export const SELECT_ALL_ROWS_PER_CALL = 500;

/**
 * Every learner matching `filters`, for "Select all", in two steps that keep database work small:
 *
 *  1. One request for every matching learner id. The list's query aggregates and sorts the whole
 *     institute whatever the page size, so this runs it once instead of once (plus a count) per page.
 *  2. Rows for those ids, SELECT_ALL_ROWS_PER_CALL at a time — a few index lookups per learner — one
 *     after another, waiting at least as long as the last batch took.
 *
 * Both read the replica. Rows come back in list order, once each.
 *
 * Pages through the list itself (fetchAllStudentPages) when the server says rows by id would not be
 * the list's rows — under custom-field, payment-status or invite filters the list shows one row per
 * matching enrollment — or when the caller may not use step one (the read-only demo user) or the
 * server does not have it yet.
 */
export const fetchAllMatchingStudents = async (
    filters: StudentFilterRequest,
    onProgress?: (loaded: number, total: number) => void
): Promise<StudentTable[]> => {
    let data: { user_ids: string[]; total: number; use_list_pages?: boolean };
    try {
        ({ data } = await authenticatedAxiosInstance.post(GET_STUDENTS_ALL_USER_IDS, filters));
    } catch (error) {
        const status = axios.isAxiosError(error) ? error.response?.status : undefined;
        if (status === 403 || status === 404 || status === 405) {
            return fetchAllStudentPages(filters, onProgress);
        }
        throw error;
    }
    if (data.use_list_pages) {
        return fetchAllStudentPages(filters, onProgress);
    }
    const userIds = data.user_ids ?? [];
    onProgress?.(0, userIds.length);

    const rows = new Map<string, StudentTable>();
    for (let start = 0; start < userIds.length; start += SELECT_ALL_ROWS_PER_CALL) {
        const startedAt = Date.now();
        const batch = userIds.slice(start, start + SELECT_ALL_ROWS_PER_CALL);
        const response = await authenticatedAxiosInstance.post<StudentTable[]>(
            GET_STUDENTS_BY_USER_IDS,
            { filter: filters, user_ids: batch }
        );
        for (const row of response.data ?? []) {
            rows.set(row.id, row);
        }
        onProgress?.(Math.min(start + batch.length, userIds.length), userIds.length);
        if (start + SELECT_ALL_ROWS_PER_CALL >= userIds.length) break;
        const took = Date.now() - startedAt;
        await wait(Math.min(ALL_STUDENTS_MAX_GAP_MS, Math.max(ALL_STUDENTS_BASE_GAP_MS, took)));
    }
    return Array.from(rows.values());
};

// React Query hook with stabilized query key
export const useStudentList = (
    filters: StudentFilterRequest,
    pageNo?: number,
    pageSize?: number
) => {
    // Stabilize the filters object by creating a consistent string representation
    // This prevents React Query from treating each render's filter object as a new key
    const stableFiltersKey = useMemo(() => {
        return JSON.stringify({
            name: filters.name || '',
            institute_ids: filters.institute_ids?.sort() || [],
            package_session_ids: filters.package_session_ids?.sort() || [],
            destination_package_session_ids: filters.destination_package_session_ids?.sort() || [],
            group_ids: filters.group_ids?.sort() || [],
            gender: filters.gender?.sort() || [],
            statuses: filters.statuses?.sort() || [],
            payment_statuses: filters.payment_statuses?.sort() || [],
            membership_types: filters.membership_types?.sort() || [],
            start_date: filters.start_date || '',
            end_date: filters.end_date || '',
            sort_columns: filters.sort_columns || {},
            session_expiry_days: filters.session_expiry_days?.sort((a, b) => a - b) || [],
            sub_org_user_types: filters.sub_org_user_types?.sort() || [],
            sub_org_ids: filters.sub_org_ids?.sort() || [],
            types: filters.types?.sort() || [],
            enroll_invite_ids: filters.enroll_invite_ids?.sort() || [],
            audience_ids: filters.audience_ids?.sort() || [],
            cities: filters.cities ? [...filters.cities].sort() : [],
            regions: filters.regions ? [...filters.regions].sort() : [],
            // Every filter the request sends must be in the key, or changing it reuses the
            // previous page (the counts refetch, the rows don't).
            journey_statuses: filters.journey_statuses ? [...filters.journey_statuses].sort() : [],
            journey_reasons: filters.journey_reasons ? [...filters.journey_reasons].sort() : [],
            sources: filters.sources ? [...filters.sources].sort() : [],
            type: filters.type || '',
            type_ids: filters.type_ids ? [...filters.type_ids].sort() : [],
            level_ids: filters.level_ids ? [...filters.level_ids].sort() : [],
            // Dropdown custom-field filters — sort both the field-id keys and each
            // field's selected values so the cache key is stable regardless of
            // selection order.
            custom_field_filters: filters.custom_field_filters
                ? Object.keys(filters.custom_field_filters)
                      .sort()
                      .reduce(
                          (obj, key) => {
                              obj[key] = [...(filters.custom_field_filters?.[key] ?? [])].sort();
                              return obj;
                          },
                          {} as Record<string, string[]>
                      )
                : {},
            // Typed (operator-aware) custom-field filters — stable ordering by
            // field, operator, then values.
            custom_field_typed_filters: (filters.custom_field_typed_filters ?? [])
                .map((f) => ({ ...f, values: [...f.values].sort() }))
                .sort((a, b) =>
                    `${a.field_id}:${a.operator ?? 'IN'}`.localeCompare(
                        `${b.field_id}:${b.operator ?? 'IN'}`
                    )
                ),
            // Campaign (UTM) filters — sorted per dimension so selection order
            // never splits the cache.
            utm_filters: filters.utm_filters
                ? Object.fromEntries(
                      Object.entries(filters.utm_filters)
                          .sort(([a], [b]) => a.localeCompare(b))
                          .map(([k, v]) => [k, Array.isArray(v) ? [...v].sort() : v])
                  )
                : undefined,
        });
    }, [filters]);

    return useQuery({
        queryKey: ['students', pageNo, pageSize, stableFiltersKey],
        queryFn: () => fetchStudents({ pageNo, pageSize, filters }),
        // Prevent refetching when window regains focus
        refetchOnWindowFocus: false,
        // Don't refetch when component remounts
        refetchOnMount: false,
        // Keep data fresh for 30 seconds to prevent duplicate fetches
        staleTime: 1000 * 30,
        // Keep data in cache for 5 minutes
        gcTime: 1000 * 60 * 5,
    });
};
