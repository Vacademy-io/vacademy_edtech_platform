// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import type { FreePreviewView } from '../-services/free-preview';

const api = vi.hoisted(() => ({ view: null as unknown, save: vi.fn() }));
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (k: string) => k }) }));
vi.mock('@/stores/students/students-list/useInstituteDetailsStore', () => ({
    useInstituteDetailsStore: () => ({ learner_portal_base_url: 'student.example.com' }),
}));
vi.mock('@/lib/learner-portal-url', () => ({ getLearnerPortalUrl: (p: string, b: string) => `https://${b}${p}` }));
vi.mock('../-services/free-preview', () => ({
    fetchCatalogueTag: async () => 'all-courses',
    freePreviewQuery: () => ({ queryKey: ['free-preview'], queryFn: async () => api.view }),
    saveFreePreview: api.save,
}));
import { FreePreviewDialog } from './FreePreviewDialog';

afterEach(cleanup);

const view: FreePreviewView = {
    lessons: [],
    choices: [
        { slide_id: 'pdf', title: 'Syllabus', kind: 'PDF', chapter_id: 'c', chapter_name: 'DEFAULT', total_pages: 84 },
        { slide_id: 'vid', title: 'Lecture 1', kind: 'VIDEO', chapter_id: 'c', chapter_name: 'DEFAULT', duration_millis: 4_671_000 },
        { slide_id: 'quiz', title: 'Quiz', chapter_id: 'c', chapter_name: 'DEFAULT' },
    ],
    course_public: true,
    funnel: { page_visitors: 0, preview_visitors: 0, leads: 0, enrolled: 0 },
};

const open = (chapterId: string | null = null) =>
    render(
        <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
            <FreePreviewDialog open onClose={vi.fn()} courseId="course" packageSessionId="ps" chapterId={chapterId} />
        </QueryClientProvider>
    );

describe('FreePreviewDialog', () => {
    it('ticks a lesson with its default limit and saves only that', async () => {
        api.view = view;
        api.save.mockResolvedValue(view);
        open();
        await screen.findByText('Lecture 1');
        const boxes = screen.getAllByRole('checkbox');
        expect((boxes[3] as HTMLButtonElement).disabled).toBe(true); // the quiz
        fireEvent.click(boxes[2]!);
        expect((screen.getByRole('textbox') as HTMLInputElement).value).toBe('10');
        fireEvent.change(screen.getByRole('textbox'), { target: { value: '' } });
        fireEvent.click(screen.getByText('save'));
        await waitFor(() => expect(api.save).toHaveBeenCalled());
        expect(api.save.mock.calls[0]![2]).toEqual({ set: [{ slide_id: 'vid', limit_value: null }], remove: [] });
        expect((await screen.findByText('viewAsVisitor')).closest('a')!.href).toBe(
            'https://student.example.com/all-courses/course'
        );
    });

    it("opened from a chapter's menu, ticks every lesson that can be free", async () => {
        api.view = view;
        open('c');
        await screen.findByText('Lecture 1');
        await waitFor(() => expect(screen.getAllByRole('textbox')).toHaveLength(2));
    });
});
