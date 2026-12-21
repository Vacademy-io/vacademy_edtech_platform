import { describe, expect, it, vi, beforeEach, afterEach } from 'vitest';
import { act, fireEvent, render, screen } from '@testing-library/react';
import { WritePostPanel } from './WritePostPanel';

/**
 * Use this topic: the panel starts the write, shows each step while it runs,
 * then hands the written post to the editor. A failure offers to try again.
 */

const STEPS = ['research', 'outline', 'write', 'check', 'seo'];
const post = {
    title: 'Allen vs Aakash for NEET droppers (2027)',
    slug: 'allen-vs-aakash',
    excerpt: 'Fees compared.',
    content_html: '<p>Body</p>',
    seo_title: 'Allen vs Aakash',
    seo_description: 'd',
    category: 'Comparison',
    tags: ['allen vs aakash'],
    template: 'SIDEBAR_TOC',
    recommended_course_ids: ['c-drop'],
    needs_review: false,
    review_notes: [],
    sources: [],
    topic_id: 't1',
};
const startWrite = vi.fn();
const getWrite = vi.fn();
vi.mock('../../-services/blog-topics-api', () => ({
    startWrite: (id: string) => startWrite(id),
    getWrite: (id: string) => getWrite(id),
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
    startWrite
        .mockReset()
        .mockResolvedValue({ id: 'w1', status: 'running', step: 'outline', steps: STEPS });
    getWrite.mockReset().mockResolvedValue({
        id: 'w1',
        status: 'done',
        step: 'seo',
        steps: STEPS,
        post,
        credits: 9,
    });
});
afterEach(() => {
    vi.useRealTimers();
});

describe('WritePostPanel', () => {
    it('shows the steps, then hands the post to the editor', async () => {
        const onDone = vi.fn();
        render(
            <WritePostPanel
                topicId="t1"
                topicTitle="Allen vs Aakash"
                onDone={onDone}
                onCancel={vi.fn()}
            />
        );
        await flush();
        expect(startWrite).toHaveBeenCalledWith('t1');
        expect(screen.getByText('Planning the post around what they miss')).toBeTruthy();
        await act(async () => {
            await vi.advanceTimersByTimeAsync(2600);
        });
        expect(getWrite).toHaveBeenCalledWith('w1');
        expect(onDone).toHaveBeenCalledWith(post, 9);
    });

    it('offers to try again or write it yourself when it fails', async () => {
        startWrite.mockRejectedValueOnce({
            response: { data: { detail: { message: 'Not enough AI credits to write a post.' } } },
        });
        const onCancel = vi.fn();
        render(<WritePostPanel topicId="t1" topicTitle="x" onDone={vi.fn()} onCancel={onCancel} />);
        await flush();
        expect(screen.getByText('Not enough AI credits to write a post.')).toBeTruthy();
        fireEvent.click(screen.getByText('Write it myself'));
        expect(onCancel).toHaveBeenCalled();
        fireEvent.click(screen.getByText('Try again'));
        await flush();
        expect(startWrite).toHaveBeenCalledTimes(2);
        expect(screen.queryByText('Try again')).toBeNull();
    });
});
