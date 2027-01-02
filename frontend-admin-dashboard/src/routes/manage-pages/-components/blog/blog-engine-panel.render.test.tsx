import { describe, expect, it, vi, beforeEach } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { BlogEnginePanel } from './BlogEnginePanel';

/** Blog engine: shows the settings and recent runs; admins save and run now; a draft opens in the editor. */

vi.mock('@/hooks/use-toast', () => ({ useToast: () => ({ toast: vi.fn() }) }));
vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst-1' }));
let isAdmin = true;
vi.mock('@/lib/auth/roleUtils', () => ({ isAdminForInstitute: () => isAdmin }));
vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'inst-1' }));
vi.mock('@/utils/userDetails', () => ({ getUserId: () => 'u1' }));
vi.mock('@/services/upload_file', () => ({ UploadFileInS3: vi.fn(), getPublicUrl: vi.fn() }));
vi.mock('@/lib/auth/axiosInstance', () => ({
    default: { get: vi.fn(() => Promise.resolve({ data: [] })), post: vi.fn() },
}));

const state = {
    settings: {
        enabled: false,
        schedule: {
            repeat: 'DAILY',
            every: 1,
            unit: 'DAY',
            weekdays: [1, 3, 5],
            day_of_month: 1,
            time: '02:00',
            tz: null,
            start_date: null,
        },
        length: null,
        images: { cover: 'AI', inline: 1, source: 'LIBRARY_FIRST' },
        mix: { comparison: 20, alternatives: 20, best_list: 30, how_to: 20, trend: 5, case_study: 5 },
        approval: 'REVIEW',
        reviewer_emails: ['a@b.in'],
        context_sources: [] as Array<{ kind: string; value: string; title?: string }>,
        context_mode: 'WITH_INSTITUTE',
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
    context: { set: false } as Record<string, unknown>,
    last_run_day: '2026-12-21',
    next_run_at: '2026-12-22T02:00:00+05:30',
    per_post: {
        length: 'STANDARD',
        text_credits: 14,
        image_credits: 10,
        credits_per_image: 5,
        max_generated_images: 2,
        total_credits: 24,
    },
    running: false,
    running_step: null,
    credits_this_month: 14,
    next_group: 'best_list',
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
const saveEngine = vi.fn<(...args: [unknown]) => Promise<typeof state>>(() =>
    Promise.resolve(state)
);
const runEngine = vi.fn(() => Promise.resolve());
vi.mock('../../-services/blog-topics-api', () => ({
    getEngine: vi.fn(),
    getEngineTraffic: vi.fn(),
    TRAFFIC_PERIODS: [7, 30, 90, 365],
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

    it('repeats weekly on chosen days, with images, and shows what a post costs', () => {
        render(<BlogEnginePanel onOpenPost={vi.fn()} />);
        expect(screen.getByText(/About 24 AI credits/)).toBeTruthy();
        expect(screen.getByText(/Next post: .*\(saved schedule\)/)).toBeTruthy();
        fireEvent.click(screen.getByRole('radio', { name: 'Weekly' }));
        fireEvent.click(screen.getByRole('button', { name: 'schedule.day.2' }));
        fireEvent.click(screen.getByRole('radio', { name: /No cover/ }));
        fireEvent.click(screen.getByText('Save settings'));
        expect(saveEngine).toHaveBeenLastCalledWith(
            expect.objectContaining({
                schedule: expect.objectContaining({ repeat: 'WEEKLY', weekdays: [1, 2, 3, 5] }),
                images: expect.objectContaining({ cover: 'NONE' }),
            })
        );
    });

    it('custom repeats every N days or weeks', () => {
        render(<BlogEnginePanel onOpenPost={vi.fn()} />);
        fireEvent.click(screen.getByRole('radio', { name: 'Custom' }));
        fireEvent.change(screen.getByLabelText('Every how many'), { target: { value: '3' } });
        fireEvent.change(screen.getByLabelText('Unit'), { target: { value: 'WEEK' } });
        expect(screen.getByRole('button', { name: 'schedule.day.4' })).toBeTruthy();
        fireEvent.click(screen.getByText('Save settings'));
        expect(saveEngine).toHaveBeenLastCalledWith(
            expect.objectContaining({
                schedule: expect.objectContaining({ repeat: 'CUSTOM', every: 3, unit: 'WEEK' }),
            })
        );
    });

    it('adds context the posts are written around and saves it with its focus', () => {
        render(<BlogEnginePanel onOpenPost={vi.fn()} />);
        fireEvent.click(screen.getByRole('button', { name: 'Note' }));
        fireEvent.change(screen.getByLabelText('Note'), {
            target: { value: 'Weekend batch for working professionals from January' },
        });
        fireEvent.click(screen.getByText('Add note'));
        expect(screen.getByText(/Save to see what reading these sources costs/)).toBeTruthy();
        fireEvent.click(screen.getByRole('radio', { name: /Only about this context/ }));
        fireEvent.click(screen.getByText('Save settings'));
        expect(saveEngine).toHaveBeenLastCalledWith(
            expect.objectContaining({
                context_mode: 'ONLY',
                context_sources: [
                    expect.objectContaining({
                        kind: 'NOTE',
                        value: 'Weekend batch for working professionals from January',
                    }),
                ],
            })
        );
    });

    it('shows what it read while the sources are unchanged', () => {
        const sources = [
            { kind: 'URL', value: 'https://nta.ac.in/notice', title: 'nta.ac.in/notice' },
        ];
        query = {
            data: {
                ...state,
                settings: { ...state.settings, context_sources: sources },
                context: {
                    set: true,
                    read: true,
                    read_at: '2026-12-20T20:40:00Z',
                    summary: 'NEET 2027 dates and the new exam pattern.',
                    sources: [
                        {
                            kind: 'URL',
                            title: 'nta.ac.in/notice',
                            url: sources[0]!.value,
                            ok: true,
                        },
                    ],
                    read_credits: 2,
                },
            },
            isLoading: false,
            isError: false,
        };
        render(<BlogEnginePanel onOpenPost={vi.fn()} />);
        expect(screen.getByText('NEET 2027 dates and the new exam pattern.')).toBeTruthy();
        fireEvent.click(screen.getByRole('button', { name: 'Remove' }));
        expect(screen.queryByText('NEET 2027 dates and the new exam pattern.')).toBeNull();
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

    it('offers the six article types, or lets the engine decide', () => {
        render(<BlogEnginePanel onOpenPost={vi.fn()} />);
        for (const label of ['Comparisons', 'Alternatives', 'Best-of lists', 'How-to guides', 'Trends and news', 'Case studies']) {
            expect(screen.getByText(label)).toBeTruthy();
        }
        expect(screen.getByText(/Next post: best-of lists/)).toBeTruthy();
        fireEvent.click(screen.getByText('Let the engine decide'));
        expect(screen.queryByLabelText('How-to guides share')).toBeNull();
        expect(screen.getByText(/the topic that scores best/)).toBeTruthy();
        fireEvent.click(screen.getByText('Save settings'));
        expect(saveEngine.mock.calls.at(-1)?.[0]).toMatchObject({ mix_mode: 'BEST' });
    });

    it('takes a custom number of posts each time, and warns above 3', () => {
        render(<BlogEnginePanel onOpenPost={vi.fn()} />);
        fireEvent.click(screen.getByText('Custom number'));
        const n = screen.getByLabelText('Number of posts each time') as HTMLInputElement;
        fireEvent.change(n, { target: { value: '6' } });
        expect(screen.getByText(/More than 3 at a time/)).toBeTruthy();
        fireEvent.change(n, { target: { value: '40' } });
        expect(n.value).toBe('10');
        fireEvent.click(screen.getByText('Save settings'));
        expect(saveEngine.mock.calls.at(-1)?.[0]).toMatchObject({ posts_per_run: 10 });
    });

    it('a website engine offers its website as context, in website words', () => {
        render(
            <BlogEnginePanel
                onOpenPost={vi.fn()}
                engineId="e1"
                websiteName="Brand A"
                websiteUrl="https://yourdomain.com/blog"
            />
        );
        expect(screen.getByText(/What Brand A's posts should be about/)).toBeTruthy();
        fireEvent.click(screen.getByText('+ Use yourdomain.com as context'));
        expect(screen.queryByText('+ Use yourdomain.com as context')).toBeNull();
        expect(screen.getByText('About this website')).toBeTruthy();
        expect(screen.queryByText('About this, for my institute')).toBeNull();
    });
    it('shows the results first, then what comes after them, then the next topics', () => {
        query = {
            data: {
                ...state,
                traffic: { days: 30, posts_live: 2, visitors: 12, views: 15, from_search: 9, visitors_7d: 5,
                           google_clicks: null, google_impressions: null, top: [], daily: [] },
            },
            isLoading: false,
            isError: false,
        };
        render(<BlogEnginePanel onOpenPost={vi.fn()} engineId="e1" afterResults={<p>Connection card</p>} />);
        const results = screen.getByText(/Results: readers from these posts/);
        const after = screen.getByText('Connection card');
        expect(results.compareDocumentPosition(after) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    });
});
