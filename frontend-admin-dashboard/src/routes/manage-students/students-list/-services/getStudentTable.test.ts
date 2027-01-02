import { afterEach, describe, expect, it, vi } from 'vitest';

vi.mock('@/lib/auth/axiosInstance', () => ({ default: { post: vi.fn() } }));

import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import {
    ALL_STUDENTS_PAGE_SIZE,
    SELECT_ALL_ROWS_PER_CALL,
    fetchAllMatchingStudents,
    fetchAllStudentPages,
} from './getStudentTable';

const post = vi.mocked(authenticatedAxiosInstance.post);

const page = (ids: string[], total: number, last: boolean) => ({
    data: {
        content: ids.map((id) => ({ id })),
        total_elements: total,
        total_pages: Math.ceil(total / ALL_STUDENTS_PAGE_SIZE),
        last,
    },
});

const ids = (from: number, count: number) => Array.from({ length: count }, (_, i) => `s${from + i}`);

afterEach(() => {
    post.mockReset();
    vi.useRealTimers();
});

describe('fetchAllStudentPages', () => {
    it('pages through every learner a thousand at a time instead of one huge request', async () => {
        vi.useFakeTimers();
        post.mockResolvedValueOnce(page(ids(0, 1000), 2500, false))
            .mockResolvedValueOnce(page(ids(1000, 1000), 2500, false))
            .mockResolvedValueOnce(page(ids(2000, 500), 2500, true));
        const progress: Array<[number, number]> = [];

        const run = fetchAllStudentPages({ institute_ids: ['inst'] } as never, (loaded, total) =>
            progress.push([loaded, total])
        );
        await vi.runAllTimersAsync();
        const rows = await run;

        expect(rows).toHaveLength(2500);
        expect(post.mock.calls.map(([url]) => url)).toEqual([
            expect.stringContaining('pageNo=0&pageSize=1000'),
            expect.stringContaining('pageNo=1&pageSize=1000'),
            expect.stringContaining('pageNo=2&pageSize=1000'),
        ]);
        expect(progress).toEqual([
            [1000, 2500],
            [2000, 2500],
            [2500, 2500],
        ]);
    });

    it('keeps a row once when it slides across a page boundary', async () => {
        vi.useFakeTimers();
        post.mockResolvedValueOnce(page(ids(0, 1000), 1500, false))
            .mockResolvedValueOnce(page(['s999', ...ids(1000, 499)], 1500, true));

        const run = fetchAllStudentPages({ institute_ids: ['inst'] } as never);
        await vi.runAllTimersAsync();

        expect(await run).toHaveLength(1499);
    });

    it('makes one request for a list that fits on a page', async () => {
        post.mockResolvedValueOnce(page(ids(0, 70), 70, true));
        expect(await fetchAllStudentPages({ institute_ids: ['inst'] } as never)).toHaveLength(70);
        expect(post).toHaveBeenCalledTimes(1);
    });
});

describe('fetchAllMatchingStudents (Select all)', () => {
    const filters = { institute_ids: ['inst'], statuses: ['ACTIVE'] } as never;

    it('reads every matching id once, then rows by id in small batches, in list order', async () => {
        vi.useFakeTimers();
        const all = ids(0, 1_200);
        post.mockImplementation(async (url: string, body: unknown) => {
            if (url.endsWith('/all/user-ids')) return { data: { user_ids: all, total: all.length } };
            const { user_ids } = body as { user_ids: string[] };
            return { data: user_ids.map((id) => ({ id: `row-${id}`, user_id: id })) };
        });
        const progress: Array<[number, number]> = [];

        const run = fetchAllMatchingStudents(filters, (loaded, total) => progress.push([loaded, total]));
        await vi.runAllTimersAsync();
        const rows = await run;

        expect(rows.map((r) => r.user_id)).toEqual(all);
        const urls = post.mock.calls.map(([url]) => url as string);
        expect(urls.filter((u) => u.endsWith('/all/user-ids'))).toHaveLength(1);
        const batches = post.mock.calls.filter(([url]) => (url as string).endsWith('/by-user-ids'));
        expect(batches.map(([, body]) => (body as { user_ids: string[] }).user_ids.length)).toEqual([
            SELECT_ALL_ROWS_PER_CALL,
            SELECT_ALL_ROWS_PER_CALL,
            200,
        ]);
        for (const [, body] of batches) {
            expect((body as { filter: unknown }).filter).toBe(filters);
        }
        expect(progress).toEqual([
            [0, 1_200],
            [500, 1_200],
            [1_000, 1_200],
            [1_200, 1_200],
        ]);
    });

    it('asks for no rows when nobody matches', async () => {
        post.mockResolvedValueOnce({ data: { user_ids: [], total: 0 } });
        expect(await fetchAllMatchingStudents(filters)).toEqual([]);
        expect(post).toHaveBeenCalledTimes(1);
    });
});

describe('fetchAllMatchingStudents falls back to the list pages', () => {
    const filters = { institute_ids: ['inst'], payment_statuses: ['FAILED'] } as never;

    it('when the list shows one row per enrollment, which rows by id cannot rebuild', async () => {
        post.mockResolvedValueOnce({
            data: { user_ids: [], total: 0, use_list_pages: true },
        }).mockResolvedValueOnce(page(ids(0, 3), 3, true));

        const rows = await fetchAllMatchingStudents(filters);

        expect(rows.map((r) => r.id)).toEqual(['s0', 's1', 's2']);
        const urls = post.mock.calls.map(([url]) => url as string);
        expect(urls[1]).toContain('pageSize=1000');
        expect(urls.some((u) => u.endsWith('/by-user-ids'))).toBe(false);
    });

    it('when the caller may not use the id step (read-only demo) or the server lacks it', async () => {
        for (const status of [403, 404, 405]) {
            post.mockReset();
            post.mockRejectedValueOnce(
                Object.assign(new Error('refused'), { isAxiosError: true, response: { status } })
            ).mockResolvedValueOnce(page(ids(0, 2), 2, true));
            expect((await fetchAllMatchingStudents(filters)).map((r) => r.id)).toEqual([
                's0',
                's1',
            ]);
        }

        post.mockReset();
        post.mockRejectedValueOnce(
            Object.assign(new Error('boom'), { isAxiosError: true, response: { status: 500 } })
        );
        await expect(fetchAllMatchingStudents(filters)).rejects.toThrow('boom');
    });
});
