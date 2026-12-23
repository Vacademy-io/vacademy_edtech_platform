/**
 * A chapter move names the place the chapter is in now and the place it goes to. The server
 * (POST /chapter/v1/move) requires all seven values.
 */
import type { ReactNode } from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const page = vi.hoisted(() => ({
    search: {} as Record<string, string | undefined>,
    destinations: [] as unknown[],
}));

vi.mock('@/lib/auth/axiosInstance', () => ({ default: { post: vi.fn() } }));
vi.mock('react-i18next', async (importOriginal) => ({
    ...(await importOriginal<object>()),
    useTranslation: () => ({ t: (key: string) => key }),
}));
vi.mock('sonner', () => ({ toast: { success: vi.fn(), warning: vi.fn(), error: vi.fn() } }));
vi.mock('@tanstack/react-router', () => ({
    useRouter: () => ({ state: { location: { search: page.search } } }),
}));
vi.mock('@/components/design-system/dialog', () => ({
    MyDialog: ({ open, children }: { open: boolean; children: ReactNode }) =>
        open ? <div>{children}</div> : null,
}));
// The picker hands over the destinations the person chose.
vi.mock('@/components/common/study-library/copy-move/copy-move-destination-picker', () => ({
    CopyMoveDestinationPicker: ({
        submitLabel,
        onSubmit,
    }: {
        submitLabel: string;
        onSubmit: (destinations: unknown[]) => unknown;
    }) => (
        <button type="button" onClick={() => onSubmit(page.destinations)}>
            {submitLabel}
        </button>
    ),
}));
// The batch of a course, session and level, spelled out so the test can read it.
vi.mock('@/stores/students/students-list/useInstituteDetailsStore', () => ({
    useInstituteDetailsStore: () => ({
        getPackageSessionId: (of: { courseId: string; sessionId: string; levelId: string }) =>
            of.courseId && of.sessionId && of.levelId
                ? `batch-of-${of.courseId}-${of.sessionId}-${of.levelId}`
                : null,
    }),
}));

import { toast } from 'sonner';
import { COPY_CHAPTER, MOVE_CHAPTER } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { useSelectedSessionStore } from '@/stores/study-library/selected-session-store';
import {
    type ModulesWithChapters,
    useModulesWithChaptersStore,
} from '@/stores/study-library/use-modules-with-chapters-store';
import { MoveToDialog } from '../-components/chapter-material/chapter-menu-options/move-dialog';
import { moduleListingChapter, moveChapterUrl, type MoveChapterRequest } from './copy-move-chapter';

const post = vi.mocked(authenticatedAxiosInstance.post);

const REQUEST: MoveChapterRequest = {
    existingPackageSessionId: 'batch-now',
    oldSubjectId: 'subject-now',
    oldModuleId: 'module-now',
    newPackageSessionId: 'batch-next',
    subjectId: 'subject-next',
    moduleId: 'module-next',
    chapterId: 'chapter-1',
};

/** What an address asks for: its path and its parameters. */
const asked = (address: unknown) => {
    const url = new URL(String(address), 'https://dash.example');
    return { path: `${url.origin}${url.pathname}`, params: Object.fromEntries(url.searchParams) };
};

const chapter = (id: string) => ({ chapter: { id } }) as ModulesWithChapters['chapters'][number];
const moduleWith = (id: string, chapterIds: string[]) =>
    ({ module: { id }, chapters: chapterIds.map(chapter) }) as ModulesWithChapters;

describe('the address of a chapter move', () => {
    it('carries every value the server requires, under the names it reads', () => {
        const { path, params } = asked(moveChapterUrl(REQUEST));

        expect(path).toBe(asked(MOVE_CHAPTER).path);
        expect(params).toEqual({
            existingPackageSessionId: 'batch-now',
            newPackageSessionId: 'batch-next',
            oldModuleId: 'module-now',
            oldSubjectId: 'subject-now',
            moduleId: 'module-next',
            chapterId: 'chapter-1',
            subjectId: 'subject-next',
        });
    });

    it.each(Object.keys(REQUEST) as (keyof MoveChapterRequest)[])(
        'is not built without %s',
        (name) => {
            expect(() => moveChapterUrl({ ...REQUEST, [name]: '' })).toThrow(name);
        }
    );
});

describe('the module that lists a chapter', () => {
    const modules = [moduleWith('module-1', ['a', 'b']), moduleWith('module-2', ['b', 'c'])];

    it('is the one module that has it', () => {
        expect(moduleListingChapter(modules, 'a')).toBe('module-1');
        expect(moduleListingChapter(modules, 'c')).toBe('module-2');
    });

    it('is not known when no module or more than one has it', () => {
        expect(moduleListingChapter(modules, 'b')).toBeUndefined();
        expect(moduleListingChapter(modules, 'z')).toBeUndefined();
        expect(moduleListingChapter(null, 'a')).toBeUndefined();
    });
});

describe('moving a chapter from the chapters page', () => {
    const DESTINATION = {
        key: 'module-next::batch-next',
        packageSessionId: 'batch-next',
        subjectId: 'subject-next',
        moduleId: 'module-next',
        label: 'Next module',
    };

    const pressMove = () => {
        const client = new QueryClient();
        render(
            <QueryClientProvider client={client}>
                <MoveToDialog openDialog="move" setOpenDialog={vi.fn()} chapter={chapter('c')} />
            </QueryClientProvider>
        );
        fireEvent.click(screen.getByRole('button', { name: 'move' }));
    };

    beforeEach(() => {
        post.mockReset().mockResolvedValue({ data: 'ok' });
        vi.mocked(toast.success).mockReset();
        vi.mocked(toast.error).mockReset();
        page.search = {
            courseId: 'course-1',
            levelId: 'level-1',
            subjectId: 'subject-now',
            moduleId: 'module-1',
            sessionId: 'session-1',
        };
        page.destinations = [DESTINATION];
        useSelectedSessionStore.setState({ selectedSession: { id: 'session-1' } as never });
        // The page was opened on module-1; the chapter is listed under module-2.
        useModulesWithChaptersStore.setState({
            modulesWithChaptersData: [moduleWith('module-1', ['a']), moduleWith('module-2', ['c'])],
        });
    });

    it('names where the chapter is now and where it goes', async () => {
        pressMove();

        await waitFor(() => expect(toast.success).toHaveBeenCalledWith('movedSuccessfully'));
        expect(post).toHaveBeenCalledTimes(1);
        expect(asked(post.mock.calls[0]?.[0])).toEqual({
            path: asked(MOVE_CHAPTER).path,
            params: {
                existingPackageSessionId: 'batch-of-course-1-session-1-level-1',
                oldSubjectId: 'subject-now',
                oldModuleId: 'module-2',
                newPackageSessionId: 'batch-next',
                subjectId: 'subject-next',
                moduleId: 'module-next',
                chapterId: 'c',
            },
        });
    });

    it('takes the module of the page address when the loaded modules do not tell', async () => {
        useModulesWithChaptersStore.setState({ modulesWithChaptersData: null });

        pressMove();

        await waitFor(() => expect(post).toHaveBeenCalledTimes(1));
        expect(asked(post.mock.calls[0]?.[0]).params.oldModuleId).toBe('module-1');
    });

    it('copies to the other chosen places and moves to the last one', async () => {
        page.destinations = [
            { ...DESTINATION, packageSessionId: 'batch-copy', moduleId: 'module-copy' },
            DESTINATION,
        ];

        pressMove();

        await waitFor(() => expect(post).toHaveBeenCalledTimes(2));
        expect(asked(post.mock.calls[0]?.[0])).toEqual({
            path: asked(COPY_CHAPTER).path,
            params: {
                packageSessionId: 'batch-copy',
                moduleId: 'module-copy',
                chapterId: 'c',
                independent: 'false',
            },
        });
        expect(asked(post.mock.calls[1]?.[0]).params).toMatchObject({
            newPackageSessionId: 'batch-next',
            moduleId: 'module-next',
        });
    });

    it.each(['subjectId', 'courseId'])(
        'sends no move when the page address has no %s',
        async (missing) => {
            page.search = { ...page.search, [missing]: undefined };

            pressMove();

            await waitFor(() => expect(toast.error).toHaveBeenCalledWith('moveFailed'));
            expect(post).not.toHaveBeenCalled();
        }
    );
});
