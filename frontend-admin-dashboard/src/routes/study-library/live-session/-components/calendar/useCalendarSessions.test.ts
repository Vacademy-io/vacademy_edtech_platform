import { beforeEach, describe, expect, it, vi } from 'vitest';
import { searchSessions, type SessionSearchRequest } from '../../-services/utils';
import { fetchAllPages } from './useCalendarSessions';

vi.mock('../../-services/utils', () => ({ searchSessions: vi.fn() }));

const search = vi.mocked(searchSessions);
const request: SessionSearchRequest = { institute_id: 'inst' };

const pageOf = (page: number, rows: number, totalPages: number) =>
    ({
        sessions: Array.from({ length: rows }, (_, i) => ({ schedule_id: `${page}-${i}` })),
        pagination: { total_pages: totalPages },
    }) as never;

describe('loading a whole month', () => {
    beforeEach(() => {
        search.mockReset();
    });

    it('reads every page, not just the first 100 classes', async () => {
        search.mockImplementation(async (r) => pageOf(r.page ?? 0, r.page === 2 ? 40 : 100, 3));
        const result = await fetchAllPages(request);
        expect(result.sessions).toHaveLength(240);
        expect(result.truncated).toBe(false);
        expect(search.mock.calls.map(([r]) => [r.page, r.size])).toEqual([
            [0, 100],
            [1, 100],
            [2, 100],
        ]);
    });

    it('stops at the cap and says so', async () => {
        search.mockImplementation(async (r) => pageOf(r.page ?? 0, 100, 25));
        const result = await fetchAllPages(request);
        expect(search).toHaveBeenCalledTimes(20);
        expect(result.truncated).toBe(true);
    });
});
