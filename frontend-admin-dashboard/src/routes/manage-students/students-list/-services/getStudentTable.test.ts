import { afterEach, describe, expect, it, vi } from 'vitest';

vi.mock('@/lib/auth/axiosInstance', () => ({ default: { post: vi.fn() } }));

import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { ALL_STUDENTS_PAGE_SIZE, fetchAllStudentPages } from './getStudentTable';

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
