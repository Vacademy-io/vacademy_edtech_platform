import { describe, expect, it, vi, beforeEach, afterEach } from 'vitest';
import { act, fireEvent, render, screen } from '@testing-library/react';
import { AddContextDialog } from './AddContextDialog';

/**
 * + Add context: sources are added (link, note, ...), the cost is shown, the
 * sources are read and summarised, and the context goes back to the form,
 * optionally saved to the Knowledge Base.
 */

vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'inst-1' }));
vi.mock('@/utils/userDetails', () => ({ getUserId: () => 'u1' }));
vi.mock('@/services/upload_file', () => ({ UploadFileInS3: vi.fn(), getPublicUrl: vi.fn() }));
vi.mock('@/constants/urls', () => ({ AI_SERVICE_BASE_URL: 'https://ai' }));
const { post, get } = vi.hoisted(() => ({
    post: vi.fn(() => Promise.resolve({ data: {} })),
    get: vi.fn(() => Promise.resolve({ data: [] })),
}));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: { post, get } }));

const brief = {
    summary: 'The NTA changed the NEET 2027 pattern.',
    subjects: ['NEET 2027'],
    facts: [{ fact: 'Negative marking stays', url: 'https://nta.ac.in/n', source: 'NTA notice' }],
    questions: [],
    search_terms: [],
};
const estimateContext = vi.fn<(...args: [unknown]) => Promise<unknown>>(() =>
    Promise.resolve({
        text_credits: 2,
        media_minutes: 0,
        credits_per_media_minute: 0.2,
        media_credits: 0,
        total_credits: 2,
        balance: 30,
    })
);
const startContext = vi.fn<(...args: [unknown]) => Promise<unknown>>(() =>
    Promise.resolve({ id: 'ctx-1', status: 'running', step: 'read', sources: null, brief: null })
);
const getContext = vi.fn<(...args: [string]) => Promise<unknown>>(() =>
    Promise.resolve({
        id: 'ctx-1',
        status: 'done',
        step: 'digest',
        credits: 2,
        sources: [
            { kind: 'URL', title: 'nta.ac.in/n', url: 'https://nta.ac.in/n', ok: true },
            { kind: 'NOTE', title: 'Note', url: null, ok: true },
        ],
        brief,
    })
);
vi.mock('../../-services/blog-topics-api', () => ({
    estimateContext: (s: unknown) => estimateContext(s),
    startContext: (s: unknown) => startContext(s),
    getContext: (id: string) => getContext(id),
    apiError: () => ({}),
}));

const flush = async () => {
    await act(async () => {
        await Promise.resolve();
    });
};

beforeEach(() => {
    vi.useFakeTimers();
    post.mockClear();
    startContext.mockClear();
});
afterEach(() => {
    vi.useRealTimers();
});

describe('AddContextDialog', () => {
    it('adds a link and a note, shows the cost, reads them and returns the context', async () => {
        const onDone = vi.fn();
        render(<AddContextDialog open onOpenChange={vi.fn()} onDone={onDone} />);
        fireEvent.click(screen.getByText('Web page'));
        fireEvent.change(screen.getByLabelText('Link'), { target: { value: 'nta.ac.in/n' } });
        fireEvent.click(screen.getByText('Add'));
        expect(screen.getByText('Paste a full link starting with https://')).toBeTruthy();
        fireEvent.change(screen.getByLabelText('Link'), {
            target: { value: 'https://nta.ac.in/n' },
        });
        fireEvent.click(screen.getByText('Add'));
        fireEvent.click(screen.getByText('Note'));
        fireEvent.change(screen.getByLabelText('Note'), {
            target: { value: 'Weekend batch in January' },
        });
        fireEvent.click(screen.getByText('Add note'));
        await flush();
        expect(screen.getByText(/Reading this uses about/).textContent).toContain('2 AI credits');

        fireEvent.click(screen.getByRole('radio', { name: /Only about this context/ }));
        fireEvent.click(screen.getByText('Read context'));
        await flush();
        expect(startContext).toHaveBeenCalledWith([
            { kind: 'URL', value: 'https://nta.ac.in/n', title: 'nta.ac.in/n' },
            { kind: 'NOTE', value: 'Weekend batch in January', title: 'Note' },
        ]);
        await act(async () => {
            await vi.advanceTimersByTimeAsync(2600);
        });
        expect(screen.getByText('The NTA changed the NEET 2027 pattern.')).toBeTruthy();

        fireEvent.click(screen.getByLabelText('Save to Knowledge Base'));
        await act(async () => {
            fireEvent.click(screen.getByText('Use this context'));
            await Promise.resolve();
        });
        expect(post).toHaveBeenCalledWith(
            'https://ai/knowledge-base/v1/institute/inst-1/items',
            expect.objectContaining({ content: expect.stringContaining('Negative marking stays') })
        );
        expect(onDone).toHaveBeenCalledWith({
            id: 'ctx-1',
            mode: 'ONLY',
            summary: 'The NTA changed the NEET 2027 pattern.',
            count: 2,
        });
    });
});
