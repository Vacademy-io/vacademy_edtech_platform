import { describe, expect, it, vi, beforeEach } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { BlogEnginePanel } from './BlogEnginePanel';

/** Blog engine: shows the settings and recent runs; admins save and run now; a draft opens in the editor. */

vi.mock('@/hooks/use-toast', () => ({ useToast: () => ({ toast: vi.fn() }) }));
vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst-1' }));
let isAdmin = true;
vi.mock('@/lib/auth/roleUtils', () => ({ isAdminForInstitute: () => isAdmin }));

const state = {
    settings: {
        enabled: false,
        frequency: 'DAILY',
        run_hour: 2,
        mix: { compare: 40, lists: 30, guides: 30 },
        approval: 'REVIEW',
        reviewer_emails: ['a@b.in'],
        monthly_credit_limit: null,
        author_name: null,
    },
    runs: [
        {
            id: 'r1',
            day: '2026-12-21',
            at: '2026-12-20T20:40:00Z',
            by: 'schedule',
            group: 'compare',
            status: 'drafted',
            topic_title: 'Allen vs Aakash',
            post_id: 'p1',
            post_title: 'Allen vs Aakash for NEET droppers',
            credits: 14,
        },
        {
            id: 'r0',
            day: '2026-12-20',
            at: '2026-12-19T20:40:00Z',
            by: 'u1',
            group: 'lists',
            status: 'skipped',
            reason: 'Not enough AI credits.',
            credits: 0,
        },
    ],
    last_run_day: '2026-12-21',
    running: false,
    running_step: null,
    credits_this_month: 14,
    next_group: 'lists',
    tz: 'Asia/Kolkata',
};
let query: Record<string, unknown> = { data: state, isLoading: false, isError: false };
const mutations: Array<ReturnType<typeof vi.fn>> = [];
vi.mock('@tanstack/react-query', async (orig) => ({
    ...(await orig<Record<string, unknown>>()),
    useQuery: () => query,
    useMutation: ({ mutationFn }: { mutationFn: (v?: unknown) => unknown }) => {
        const mutate = vi.fn((v?: unknown) => mutationFn(v));
        mutations.push(mutate);
        return { mutate, isPending: false };
    },
    useQueryClient: () => ({ setQueryData: vi.fn(), invalidateQueries: vi.fn() }),
}));
const saveEngine = vi.fn<(...args: [unknown]) => Promise<typeof state>>(() => Promise.resolve(state));
const runEngine = vi.fn(() => Promise.resolve());
vi.mock('../../-services/blog-topics-api', () => ({
    getEngine: vi.fn(),
    saveEngine: (s: unknown) => saveEngine(s),
    runEngine: () => runEngine(),
    apiError: () => ({}),
    isNotAvailable: (err: { code?: string }) => err?.code === 'not_available',
}));

beforeEach(() => {
    isAdmin = true;
    query = { data: state, isLoading: false, isError: false };
    saveEngine.mockClear();
    runEngine.mockClear();
});

describe('BlogEnginePanel', () => {
    it('saves the schedule with the reviewers and runs now', () => {
        render(<BlogEnginePanel onOpenPost={vi.fn()} />);
        fireEvent.click(screen.getByRole('switch'));
        fireEvent.change(screen.getByLabelText('Email the reviewers'), {
            target: { value: 'a@b.in, x@y.com, bad' },
        });
        fireEvent.click(screen.getByText('Save settings'));
        expect(saveEngine).toHaveBeenCalledWith(
            expect.objectContaining({
                enabled: true,
                reviewer_emails: ['a@b.in', 'x@y.com'],
                approval: 'REVIEW',
            })
        );
        fireEvent.click(screen.getByText('Run now'));
        expect(runEngine).toHaveBeenCalled();
    });

    it('lists runs and opens a draft in the editor', () => {
        const onOpenPost = vi.fn();
        render(<BlogEnginePanel onOpenPost={onOpenPost} />);
        expect(screen.getByText('Allen vs Aakash for NEET droppers')).toBeTruthy();
        expect(screen.getByText('Draft to review')).toBeTruthy();
        expect(screen.getByText(/Not enough AI credits/)).toBeTruthy();
        fireEvent.click(screen.getByText('Open'));
        expect(onOpenPost).toHaveBeenCalledWith('p1');
    });

    it('is read-only for someone who is not an admin', () => {
        isAdmin = false;
        render(<BlogEnginePanel onOpenPost={vi.fn()} />);
        expect(screen.queryByText('Save settings')).toBeNull();
        expect(screen.queryByText('Run now')).toBeNull();
        expect((screen.getByRole('switch') as HTMLButtonElement).disabled).toBe(true);
    });

    it('says so when the blog engine is switched off for the institute', () => {
        query = {
            data: undefined,
            isLoading: false,
            isError: true,
            error: { code: 'not_available' },
        };
        render(<BlogEnginePanel onOpenPost={vi.fn()} />);
        expect(
            screen.getByText('The blog engine is not available for your institute.')
        ).toBeTruthy();
    });
});
