import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import type { orderChapterPayloadType } from '@/routes/study-library/courses/-types/order-payload';

const axiosMock = vi.hoisted(() => ({
    get: vi.fn(),
    post: vi.fn(),
    put: vi.fn(),
    delete: vi.fn(),
}));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: axiosMock }));
vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }));
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (key: string) => key }) }));
vi.mock('@tanstack/react-router', () => ({
    useRouter: () => ({
        state: {
            location: {
                search: {
                    moduleId: 'module-1',
                    subjectId: 'subject-1',
                    courseId: 'course-1',
                    levelId: 'level-1',
                    sessionId: 'session-1',
                },
            },
        },
    }),
}));
// The same objects on every render, as the real stores give: the component's effects depend on them.
const stores = vi.hoisted(() => ({
    modules: { modulesWithChaptersData: [] },
    chapters: [],
}));
vi.mock('@/stores/study-library/use-modules-with-chapters-store', () => ({
    useModulesWithChaptersStore: () => stores.modules,
}));
vi.mock('@/stores/students/students-list/useInstituteDetailsStore', () => ({
    useInstituteDetailsStore: () => ({
        getPackageSessionId: () => 'batch-1',
        getSessionNameById: () => '2026',
    }),
}));
vi.mock(
    '@/utils/helpers/study-library-helpers.ts/get-list-from-stores/getChaptersByModuleId',
    () => ({ getChaptersByModuleId: () => stores.chapters })
);
vi.mock(
    '@/routes/study-library/courses/course-details/subjects/modules/chapters/-services/delete-chapter',
    () => ({ useDeleteChapter: () => ({ mutateAsync: vi.fn() }) })
);
vi.mock('./chapter-material/add-chapters/add-chapter-button', () => ({
    AddChapterButton: () => null,
}));

const NEW_ORDER: orderChapterPayloadType[] = [
    { chapter_id: 'chapter-2', package_session_id: 'batch-1', chapter_order: 1 },
    { chapter_id: 'chapter-1', package_session_id: 'batch-1', chapter_order: 2 },
];
// The list itself is not under test: a button stands in for dropping a chapter in a new place.
vi.mock('./chapter-material/chapters', () => ({
    Chapters: ({
        onOrderChange,
    }: {
        onOrderChange: (payload: orderChapterPayloadType[]) => void;
    }) => (
        <button type="button" onClick={() => onOrderChange(NEW_ORDER)}>
            drop chapter
        </button>
    ),
}));

import { toast } from 'sonner';
import { ChapterMaterial } from './chapter-material';

const REFUSED = 'You can change only the chapters of your own batches.';

const refused = (data: unknown) =>
    Object.assign(new Error('Request failed with status code 403'), {
        response: { status: 403, data },
    });

const renderChapters = () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    return render(
        <QueryClientProvider client={client}>
            <ChapterMaterial currentModuleId="module-1" />
        </QueryClientProvider>
    );
};

beforeEach(() => {
    Object.values(axiosMock).forEach((fn) => fn.mockReset());
    vi.mocked(toast.success).mockClear();
    vi.mocked(toast.error).mockClear();
});

describe('saving a new chapter order', () => {
    it('shows the sentence of a refusal', async () => {
        axiosMock.put.mockRejectedValue(refused({ ex: REFUSED, responseCode: '403 FORBIDDEN' }));
        renderChapters();

        fireEvent.click(screen.getByText('drop chapter'));

        await waitFor(() => expect(toast.error).toHaveBeenCalledWith(REFUSED));
        expect(toast.error).toHaveBeenCalledTimes(1);
        expect(axiosMock.put).toHaveBeenCalledTimes(1);
        expect(axiosMock.put.mock.calls[0]?.[1]).toEqual(NEW_ORDER);
    });

    it('shows the general text when the failure carries no sentence', async () => {
        axiosMock.put.mockRejectedValue(new Error('Network Error'));
        renderChapters();

        fireEvent.click(screen.getByText('drop chapter'));

        await waitFor(() => expect(toast.error).toHaveBeenCalledWith('failedToSaveChapterOrder'));
    });

    it('shows no error when the server accepts the order', async () => {
        axiosMock.put.mockResolvedValue({ data: 'ok' });
        renderChapters();

        fireEvent.click(screen.getByText('drop chapter'));

        await waitFor(() => expect(axiosMock.put).toHaveBeenCalledTimes(1));
        await new Promise((resolve) => setTimeout(resolve, 0));
        expect(toast.error).not.toHaveBeenCalled();
    });

    it('reports a refused save also when a newer drop followed before its answer', async () => {
        let refuseFirst: (reason: unknown) => void = () => {};
        axiosMock.put
            .mockImplementationOnce(
                () =>
                    new Promise((_resolve, reject) => {
                        refuseFirst = reject;
                    })
            )
            .mockResolvedValueOnce({ data: 'ok' });
        renderChapters();

        fireEvent.click(screen.getByText('drop chapter'));
        fireEvent.click(screen.getByText('drop chapter'));
        await waitFor(() => expect(axiosMock.put).toHaveBeenCalledTimes(2));
        refuseFirst(refused({ ex: REFUSED }));

        await waitFor(() => expect(toast.error).toHaveBeenCalledWith(REFUSED));
        expect(toast.error).toHaveBeenCalledTimes(1);
    });
});
