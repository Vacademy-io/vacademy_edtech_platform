import { useMemo } from 'react';
import { useQueries, useQuery } from '@tanstack/react-query';
import { fetchCourseStudyLibraryDetails } from '@/routes/study-library/courses/-services/getStudyLibraryDetails';
import { fetchModulesWithChapters } from '@/routes/study-library/courses/-services/getModulesWithChapters';
import {
    fetchChaptersWithSlides,
    fetchDirectSlides,
} from '@/routes/study-library/courses/-services/getAllSlides';
import type {
    CourseWithSessionsType,
    SubjectType,
} from '@/stores/study-library/use-study-library-store';
import type { ModulesWithChapters } from '@/stores/study-library/use-modules-with-chapters-store';
import {
    boardItemsForSlides,
    isPlaceholderName,
} from '@/components/common/class-board/board-library';
import type {
    BoardLibraryItem,
    LibrarySlideLike,
} from '@/components/common/class-board/board-library';

/**
 * The batch's course structure for the content drawer, read with the same
 * study-library calls the course screens make (so a restricted branch teacher
 * sees exactly what those return for the batch):
 *   course-init            → the subjects of the batch's level + session
 *   modules-with-chapters  → per subject (all, once the drawer is open)
 *   chapters-with-slides   → per module, when it is opened or a search is on
 *   slides?packageSessionId → courses that hold slides directly
 * Own query keys: the course screens' queries also fill their stores.
 */

const STALE_MS = 5 * 60 * 1000;

export interface BoardBatchRef {
    packageSessionId: string;
    courseId: string;
    levelId: string;
    sessionId: string;
}

/** The batch's course (for its subjects). Shared by the drawer, "Save to lecture" and "Teach this". */
export const boardCourseQuery = (courseId: string) => ({
    queryKey: ['CLASS_BOARD_LIBRARY', 'course', courseId] as const,
    queryFn: () => fetchCourseStudyLibraryDetails(courseId),
    staleTime: STALE_MS,
});

/** One subject's modules with their lectures (chapters) for the batch. */
export const boardModulesQuery = (subjectId: string, packageSessionId: string) => ({
    queryKey: ['CLASS_BOARD_LIBRARY', 'modules', subjectId, packageSessionId] as const,
    queryFn: async (): Promise<ModulesWithChapters[]> => {
        const data = await fetchModulesWithChapters(subjectId, packageSessionId);
        return Array.isArray(data) ? data : [];
    },
    staleTime: STALE_MS,
});

export interface LibraryChapter {
    id: string;
    name: string;
    items: BoardLibraryItem[];
}

export interface LibraryModule {
    id: string;
    name: string;
    /** Null until its slides have been asked for. */
    chapters: LibraryChapter[] | null;
    loading: boolean;
    failed: boolean;
}

export interface LibrarySubject {
    id: string;
    name: string;
    modules: LibraryModule[] | null;
    loading: boolean;
    failed: boolean;
}

export interface BoardLibrary {
    loading: boolean;
    failed: boolean;
    subjects: LibrarySubject[];
    /** Slides held directly by the batch (no subjects). */
    directItems: BoardLibraryItem[];
    /** True while a search still waits for some modules' slides. */
    searchLoading: boolean;
    retry: () => void;
}

export function subjectsOf(data: unknown, batch: BoardBatchRef): SubjectType[] {
    const courses = (Array.isArray(data) ? data : data ? [data] : []) as CourseWithSessionsType[];
    const course = courses.find((item) => item?.course?.id === batch.courseId) ?? courses[0];
    const session = (course?.sessions || []).find(
        (item) => item.session_dto?.id === batch.sessionId
    );
    const level = session?.level_with_details?.find((item) => item.id === batch.levelId);
    return (level?.subjects || [])
        .slice()
        .sort((a, b) => (a.subject_order ?? 0) - (b.subject_order ?? 0));
}

interface ChapterWithSlidesLike {
    chapter?: { id?: string; chapter_name?: string; status?: string; chapter_order?: number };
    slides?: LibrarySlideLike[];
}

export function useBoardLibrary(
    batch: BoardBatchRef | null,
    options: { enabled: boolean; openModuleIds: readonly string[]; loadAll: boolean }
): BoardLibrary {
    const enabled = options.enabled && !!batch;
    const packageSessionId = batch?.packageSessionId ?? '';

    const course = useQuery({
        ...boardCourseQuery(batch?.courseId ?? ''),
        enabled: enabled && !!batch?.courseId,
    });
    const subjects = useMemo(
        () => (batch && course.data ? subjectsOf(course.data, batch) : []),
        [batch, course.data]
    );

    const moduleQueries = useQueries({
        queries: subjects.map((subject) => ({
            ...boardModulesQuery(subject.id, packageSessionId),
            enabled,
        })),
    });

    const moduleIds: string[] = [];
    // A subject with a single module shows its lectures straight away.
    const autoOpen: Record<string, true> = {};
    moduleQueries.forEach((query) => {
        const live = (query.data || []).filter(
            (entry) =>
                !!entry?.module?.id && (entry.module.status || '').toUpperCase() !== 'DELETED'
        );
        live.forEach((entry) => moduleIds.push(entry.module.id));
        if (live.length === 1 && live[0]) autoOpen[live[0].module.id] = true;
    });
    const wanted = (moduleId: string) =>
        options.loadAll ||
        autoOpen[moduleId] === true ||
        options.openModuleIds.indexOf(moduleId) >= 0;

    const slideQueries = useQueries({
        queries: moduleIds.map((moduleId) => ({
            queryKey: ['CLASS_BOARD_LIBRARY', 'slides', moduleId, packageSessionId],
            queryFn: async (): Promise<ChapterWithSlidesLike[]> => {
                const data = await fetchChaptersWithSlides(moduleId, packageSessionId);
                return Array.isArray(data) ? data : [];
            },
            enabled: enabled && wanted(moduleId),
            staleTime: STALE_MS,
        })),
    });

    const noSubjects = enabled && course.isSuccess && subjects.length === 0;
    const direct = useQuery({
        queryKey: ['CLASS_BOARD_LIBRARY', 'direct', packageSessionId],
        queryFn: async (): Promise<LibrarySlideLike[]> => {
            const data = await fetchDirectSlides(packageSessionId);
            return Array.isArray(data) ? data : [];
        },
        enabled: noSubjects,
        staleTime: STALE_MS,
    });

    const slidesByModule: Record<string, (typeof slideQueries)[number]> = {};
    moduleIds.forEach((moduleId, i) => {
        const query = slideQueries[i];
        if (query) slidesByModule[moduleId] = query;
    });

    const tree: LibrarySubject[] = subjects.map((subject, i) => {
        const query = moduleQueries[i];
        const modules = query?.data
            ? query.data
                  .filter(
                      (entry) =>
                          !!entry?.module?.id &&
                          (entry.module.status || '').toUpperCase() !== 'DELETED'
                  )
                  .map((entry): LibraryModule => {
                      const slides = slidesByModule[entry.module.id];
                      const chapters = slides?.data
                          ? slides.data
                                .filter(
                                    (item) =>
                                        !!item?.chapter?.id &&
                                        (item.chapter.status || '').toUpperCase() !== 'DELETED'
                                )
                                .slice()
                                .sort(
                                    (a, b) =>
                                        (a.chapter?.chapter_order ?? 0) -
                                        (b.chapter?.chapter_order ?? 0)
                                )
                                .map(
                                    (item): LibraryChapter => ({
                                        id: item.chapter?.id || '',
                                        name: isPlaceholderName(item.chapter?.chapter_name)
                                            ? ''
                                            : item.chapter?.chapter_name || '',
                                        items: boardItemsForSlides(
                                            item.slides,
                                            item.chapter?.id || null
                                        ),
                                    })
                                )
                          : null;
                      return {
                          id: entry.module.id,
                          name: isPlaceholderName(entry.module.module_name)
                              ? ''
                              : entry.module.module_name,
                          chapters,
                          loading: !!slides && slides.isFetching && !slides.data,
                          failed: !!slides && slides.isError,
                      };
                  })
            : null;
        return {
            id: subject.id,
            name: isPlaceholderName(subject.subject_name) ? '' : subject.subject_name,
            modules,
            loading: !!query && query.isLoading,
            failed: !!query && query.isError,
        };
    });

    const searchLoading =
        options.loadAll &&
        (moduleQueries.some((query) => query.isLoading) ||
            slideQueries.some((query) => query.isLoading));

    return {
        loading: enabled && (course.isLoading || (noSubjects && direct.isLoading)),
        failed: course.isError || (noSubjects && direct.isError),
        subjects: tree,
        directItems: noSubjects ? boardItemsForSlides(direct.data, null) : [],
        searchLoading,
        retry: () => {
            void course.refetch();
            moduleQueries.forEach((query) => {
                if (query.isError) void query.refetch();
            });
            slideQueries.forEach((query) => {
                if (query.isError) void query.refetch();
            });
            if (noSubjects) void direct.refetch();
        },
    };
}
