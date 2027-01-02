import { describe, expect, it, vi, beforeEach, afterEach } from 'vitest';
import { act, fireEvent, render, screen } from '@testing-library/react';
import { FindTopicsDialog } from './FindTopicsDialog';

/**
 * Find topics on New post: opening runs one search (with live steps), then shows
 * ONE topic, why it was picked and what it beat. "Find another" runs again
 * without the topics already shown.
 */

vi.mock('@/hooks/use-toast', () => ({ useToast: () => ({ toast: vi.fn() }) }));

const topic = {
    id: 'topic-1',
    kind: 'NEW',
    title: 'Allen vs Aakash for NEET droppers',
    format: 'COMPARISON',
    blog_type_label: 'Comparison',
    primary_keyword: 'allen vs aakash',
    why_now: null,
    score: 82,
    metrics: { volume: 1300, difficulty: 20 },
    evidence: { sources: { call: 4 } },
    form: { title: 'Allen vs Aakash for NEET droppers', target_keyword: 'allen vs aakash' },
};
const STEPS = ['brief', 'plan', 'collect', 'group', 'measure', 'rank'];
const running = (step: string) => ({
    id: 'job-1',
    status: 'running',
    step,
    steps: STEPS,
    error: null,
    credits: null,
});
const done = {
    id: 'job-1',
    status: 'done',
    step: 'rank',
    steps: STEPS,
    error: null,
    credits: 6,
    topic,
    why: {
        score: 82,
        reasons: [
            'Your leads asked about it on sales calls (4 times)',
            'About 1,300 searches a month',
        ],
        versus: [
            {
                id: 'topic-2',
                title: 'NEET fees 2027',
                score: 61,
                lost_on: 'fewer people search for it',
            },
        ],
        value: {
            course: 'NEET Dropper 2027',
            currency: 'INR',
            student_value: 45000,
            value_from: 'paid',
            rate: 0.111,
            rate_from: 'course',
            stage: 'BUYING',
            per_lead: 5000,
            monthly: 90000,
            leads: 18,
            students: 2,
        },
        plan: 'Push the dropper course nationwide.',
        competing_with: [
            { name: 'Allen Career Institute', rating: 4.5, reviews: 900, source: 'maps', rank: 2 },
            { name: 'Motion', rating: null, reviews: null, source: 'leads', rank: null },
        ],
        notes: [],
    },
};

const startFind = vi.fn<(...args: [string[], unknown?]) => Promise<unknown>>();
const getFind = vi.fn();
const rejectTopic = vi.fn<(...args: [string, string]) => Promise<void>>(() => Promise.resolve());
const estimateWrite = vi.fn<(...args: [string, unknown]) => Promise<unknown>>(() =>
    Promise.resolve({
        length: 'STANDARD',
        text_credits: 12,
        image_credits: 10,
        credits_per_image: 5,
        max_generated_images: 2,
        total_credits: 22,
        balance: 40,
    })
);
// vi.mock is hoisted above this file's other lines, so what it uses must be hoisted too.
const { DEFAULT_OPTIONS } = vi.hoisted(() => ({
    DEFAULT_OPTIONS: { length: null, images: { cover: 'AI', inline: 1, source: 'LIBRARY_FIRST' } },
}));
vi.mock('../../-services/blog-topics-api', () => ({
    DEFAULT_WRITE_OPTIONS: DEFAULT_OPTIONS,
    estimateWrite: (id: string, o: unknown) => estimateWrite(id, o),
    startFind: (ids: string[], ctx?: unknown) => startFind(ids, ctx),
    getFind: (id: string) => getFind(id),
    rejectTopic: (id: string, r: string) => rejectTopic(id, r),
    apiError: (err: { response?: { data?: { detail?: unknown } } }) =>
        err?.response?.data?.detail ?? {},
}));

const flush = async () => {
    await act(async () => {
        await Promise.resolve();
    });
};

beforeEach(() => {
    vi.useFakeTimers();
    startFind.mockReset().mockResolvedValue(running('collect'));
    getFind.mockReset().mockResolvedValue(done);
    rejectTopic.mockClear();
});
afterEach(() => {
    vi.useRealTimers();
});

describe('FindTopicsDialog', () => {
    it('shows the steps while it searches, then one topic with why and what it beat', async () => {
        const onPick = vi.fn();
        const onOpenChange = vi.fn();
        render(<FindTopicsDialog open onOpenChange={onOpenChange} onPick={onPick} />);
        await flush();
        expect(startFind).toHaveBeenCalledWith([], undefined);
        expect(
            screen.getByText(
                "Reading Google searches, rivals near you, forums, news and your leads' questions"
            )
        ).toBeTruthy();
        expect(screen.queryByText('Use this topic')).toBeNull();

        await act(async () => {
            await vi.advanceTimersByTimeAsync(2100);
        });
        expect(getFind).toHaveBeenCalledWith('job-1');
        expect(screen.getByText('Allen vs Aakash for NEET droppers')).toBeTruthy();
        expect(screen.getByText('Your leads asked about it on sales calls (4 times)')).toBeTruthy();
        expect(screen.getByText('NEET fees 2027')).toBeTruthy();
        expect(screen.getByText(/fewer people search for it/)).toBeTruthy();
        expect(screen.getByText('Competing with')).toBeTruthy();
        expect(screen.getByText(/About ₹90,000 a month/)).toBeTruthy();
        expect(screen.getByText(/about 2 of them becoming students/)).toBeTruthy();
        expect(screen.getByText(/1 in 9 enquiries for NEET Dropper 2027/)).toBeTruthy();
        expect(screen.getByText('Push the dropper course nationwide.')).toBeTruthy();
        expect(screen.getByText(/4.5★ \(900 reviews\)/)).toBeTruthy();
        expect(screen.getByText(/ranks #2 for this today/)).toBeTruthy();
        expect(screen.getByText(/your leads mention them/)).toBeTruthy();
        expect(screen.getByText('Used 6 AI credits.')).toBeTruthy();

        // Use this topic first asks how to write it, with what it will cost
        fireEvent.click(screen.getByText('Use this topic'));
        expect(onPick).not.toHaveBeenCalled();
        expect(screen.getByText('How to write it')).toBeTruthy();
        await act(async () => {
            await vi.advanceTimersByTimeAsync(300);
        });
        expect(estimateWrite).toHaveBeenCalledWith('topic-1', DEFAULT_OPTIONS);
        expect(screen.getByText(/About 22 AI credits/)).toBeTruthy();
        expect(screen.getByText(/You have 40 credits/)).toBeTruthy();
        fireEvent.click(screen.getByRole('radio', { name: /No cover/ }));
        fireEvent.click(screen.getByText('Write the post'));
        expect(onPick).toHaveBeenCalledWith(topic, {
            ...DEFAULT_OPTIONS,
            images: { ...DEFAULT_OPTIONS.images, cover: 'NONE' },
            context_id: null,
        });
        expect(onOpenChange).toHaveBeenCalledWith(false);
    });

    it('Find another searches again without the topic already shown', async () => {
        startFind.mockResolvedValueOnce(done);
        render(<FindTopicsDialog open onOpenChange={vi.fn()} onPick={vi.fn()} />);
        await flush();
        expect(screen.getByText('Allen vs Aakash for NEET droppers')).toBeTruthy();
        fireEvent.click(screen.getByText('Find another'));
        await flush();
        expect(startFind).toHaveBeenLastCalledWith(['topic-1'], undefined);
    });

    it('says when the AI credits run out', async () => {
        startFind.mockRejectedValueOnce({
            response: {
                data: {
                    detail: {
                        code: 'no_credits',
                        message: 'Not enough AI credits to find a topic.',
                    },
                },
            },
        });
        render(<FindTopicsDialog open onOpenChange={vi.fn()} onPick={vi.fn()} />);
        await flush();
        expect(screen.getByText('Not enough AI credits to find a topic.')).toBeTruthy();
        expect(screen.getByText('Try again')).toBeTruthy();
    });

    it('searches around an added context and hands its id to the writer', async () => {
        startFind.mockResolvedValueOnce(done);
        const onPick = vi.fn();
        render(
            <FindTopicsDialog
                open
                onOpenChange={vi.fn()}
                onPick={onPick}
                context={{ id: 'ctx-1', mode: 'ONLY' }}
            />
        );
        await flush();
        expect(startFind).toHaveBeenCalledWith([], { id: 'ctx-1', mode: 'ONLY' });
        fireEvent.click(screen.getByText('Use this topic'));
        fireEvent.click(screen.getByText('Write the post'));
        expect(onPick).toHaveBeenCalledWith(
            topic,
            expect.objectContaining({ context_id: 'ctx-1' })
        );
    });

    it('an empty first Find says nothing was found, not that everything was shown', async () => {
        startFind.mockResolvedValueOnce({ ...done, topic: null, why: null, shown: 0 });
        render(<FindTopicsDialog open onOpenChange={vi.fn()} onPick={vi.fn()} />);
        await flush();
        expect(screen.getByText('No topic found this time')).toBeTruthy();
        expect(screen.queryByText(/already shown/)).toBeNull();
    });

    it('an empty Find another says everything was already shown', async () => {
        startFind.mockResolvedValueOnce({ ...done, topic: null, why: null, shown: 3 });
        render(<FindTopicsDialog open onOpenChange={vi.fn()} onPick={vi.fn()} />);
        await flush();
        expect(screen.getByText('No new topic this time')).toBeTruthy();
    });
});
