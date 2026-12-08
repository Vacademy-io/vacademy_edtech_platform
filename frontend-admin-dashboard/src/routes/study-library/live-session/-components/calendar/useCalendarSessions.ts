import { useQuery } from '@tanstack/react-query';
import {
    searchSessions,
    type SessionSearchRequest,
    type SessionSearchResponseItem,
} from '../../-services/utils';
import { isTaughtBy } from './calendar-utils';

/** The most the search endpoint returns per page. */
const PAGE_SIZE = 100;
const MAX_PAGES = 20;

export interface CalendarSessionsResult {
    sessions: SessionSearchResponseItem[];
    /** True when the month holds more classes than were loaded. */
    truncated: boolean;
}

export const fetchAllPages = async (
    request: SessionSearchRequest
): Promise<CalendarSessionsResult> => {
    const bySchedule = new Map<string, SessionSearchResponseItem>();
    let totalPages = 1;
    // One page at a time: a busy month must not fire a burst of searches.
    for (let page = 0; page < Math.min(totalPages, MAX_PAGES); page++) {
        const response = await searchSessions({ ...request, page, size: PAGE_SIZE });
        response.sessions.forEach((s) => bySchedule.set(s.schedule_id, s));
        totalPages = response.pagination.total_pages;
    }
    return { sessions: Array.from(bySchedule.values()), truncated: totalPages > MAX_PAGES };
};

interface Params {
    instituteId: string;
    from: string;
    to: string;
    batchIds?: string[];
    /** Set for a teacher: only the classes this user teaches. */
    teacherUserId?: string;
}

export const useCalendarSessions = ({ instituteId, from, to, batchIds, teacherUserId }: Params) => {
    const request: SessionSearchRequest = {
        institute_id: instituteId,
        statuses: ['LIVE'],
        start_date: from,
        end_date: to,
        sort_by: 'meetingDate',
        sort_direction: 'ASC',
        ...(batchIds ? { batch_ids: batchIds } : {}),
        ...(teacherUserId ? { assigned_to_me: true } : {}),
    };

    return useQuery<CalendarSessionsResult, Error>({
        // Prefixed `sessionSearch` so deleting or editing a class refreshes the calendar too.
        queryKey: ['sessionSearch', 'calendar', request, teacherUserId],
        queryFn: async () => {
            // A chosen course with no batches matches nothing. Sent as an empty list, the
            // server would read it as "no filter" and return every class.
            if (batchIds && !batchIds.length) return { sessions: [], truncated: false };
            const result = await fetchAllPages(request);
            if (!teacherUserId) return result;
            return {
                ...result,
                sessions: result.sessions.filter((s) => isTaughtBy(s, teacherUserId)),
            };
        },
        enabled: !!instituteId,
        // Reload on every visit, so a class just scheduled or edited shows up, but not
        // on every window focus: a busy month is several requests.
        refetchOnMount: 'always',
        staleTime: 30_000,
    });
};
