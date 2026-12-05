import { useMemo } from 'react';
import { useQueries, useQuery } from '@tanstack/react-query';
import type { QueryClient } from '@tanstack/react-query';
import { useContentScope } from '@/services/content-scope';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import {
    findLecturePlace,
    lectureDestinations,
} from '@/components/common/class-board/board-lectures';
import type {
    LectureDestinations,
    LectureTreeSubject,
} from '@/components/common/class-board/board-lectures';
import { boardCourseQuery, boardModulesQuery, subjectsOf } from './use-board-library';
import type { BoardBatchRef } from './use-board-library';

/**
 * The lectures of the batch a board can be saved into, already narrowed by
 * branch-lecture rules (see board-lectures.ts). Same study-library calls and
 * cache as the content drawer.
 */
export interface BoardLectures extends LectureDestinations {
    loading: boolean;
    failed: boolean;
    refetch: () => void;
}

export function useBoardLectures(batch: BoardBatchRef | null, enabled: boolean): BoardLectures {
    const scope = useContentScope();
    const batches = useInstituteDetailsStore((s) => s.instituteDetails?.batches_for_sessions);
    const on = enabled && !!batch;
    const packageSessionId = batch?.packageSessionId ?? '';
    const course = useQuery({
        ...boardCourseQuery(batch?.courseId ?? ''),
        enabled: on && !!batch?.courseId,
    });
    const subjects = useMemo(
        () => (batch && course.data ? subjectsOf(course.data, batch) : []),
        [batch, course.data]
    );
    const moduleQueries = useQueries({
        queries: subjects.map((subject) => ({
            ...boardModulesQuery(subject.id, packageSessionId),
            enabled: on,
        })),
    });

    const tree: LectureTreeSubject[] = subjects.map((subject, i) => ({
        id: subject.id,
        name: subject.subject_name,
        modules: moduleQueries[i]?.data ?? null,
    }));
    const courseBatchIds = (batches ?? [])
        .filter((item) => item.package_dto?.id === batch?.courseId)
        .map((item) => item.id);
    const destinations = lectureDestinations({
        subjects: tree,
        scope,
        batchId: packageSessionId,
        courseBatchIds,
    });
    return {
        ...destinations,
        loading: on && (course.isLoading || moduleQueries.some((query) => query.isLoading)),
        failed: course.isError || moduleQueries.some((query) => query.isError),
        refetch: () => {
            void course.refetch();
            moduleQueries.forEach((query) => void query.refetch());
        },
    };
}

/** Where a lecture sits in the course (for the Teach deep link). Null when it is not in this batch's course. */
export async function lookUpLecturePlace(
    queryClient: QueryClient,
    batch: BoardBatchRef,
    chapterId: string | null
): Promise<{ subjectId: string; moduleId: string } | null> {
    return (await lookUpLecture(queryClient, batch, chapterId)).place;
}

/**
 * The same look-up, also saying whether the course gave this user anything at
 * all for the batch (`nothingToRead`: no module in any subject) — the sign of
 * a batch they cannot open, as opposed to a lecture that is gone.
 */
export async function lookUpLecture(
    queryClient: QueryClient,
    batch: BoardBatchRef,
    chapterId: string | null
): Promise<{ place: { subjectId: string; moduleId: string } | null; nothingToRead: boolean }> {
    if (!chapterId) return { place: null, nothingToRead: false };
    const course = await queryClient.fetchQuery(boardCourseQuery(batch.courseId));
    const subjects = subjectsOf(course, batch);
    const tree: LectureTreeSubject[] = await Promise.all(
        subjects.map(async (subject) => ({
            id: subject.id,
            name: subject.subject_name,
            modules: await queryClient.fetchQuery(
                boardModulesQuery(subject.id, batch.packageSessionId)
            ),
        }))
    );
    return {
        place: findLecturePlace(tree, chapterId),
        nothingToRead: tree.every((subject) => (subject.modules || []).length === 0),
    };
}
