import { lectureBatchOptions, resolveLectureAccess } from '@/lib/content-scope';
import type { ContentScope } from '@/lib/content-scope';
import { isPlaceholderName } from './board-library';

/**
 * Where a board may be saved as a slide: the lectures (chapters) of the batch,
 * grouped subject → module. With branch lectures on and a restricted user,
 * only lectures that live entirely in their own batches are offered (the
 * server refuses the others), plus a new lecture for the batch that is open.
 * Pure — see the tests.
 */

export interface LectureTreeChapter {
    chapter?: { id?: string; chapter_name?: string; status?: string; chapter_order?: number };
    chapter_in_package_sessions?: string[] | null;
}
export interface LectureTreeModule {
    module?: { id?: string; module_name?: string; status?: string };
    chapters?: LectureTreeChapter[] | null;
}
export interface LectureTreeSubject {
    id: string;
    name: string;
    /** Null while this subject's modules are still loading. */
    modules: LectureTreeModule[] | null;
}

export interface LectureOption {
    chapterId: string;
    name: string;
}
export interface ModuleOption {
    subjectId: string;
    subjectName: string;
    moduleId: string;
    moduleName: string;
    lectures: LectureOption[];
}

export interface LectureDestinations {
    /** Every module of the batch (a new lecture can go into any of them). */
    modules: ModuleOption[];
    /** False when a restricted user is looking at a batch that is not theirs. */
    canCreate: boolean;
    /** Batches a new lecture is created for: the batch that is open. */
    newLectureBatchIds: string[];
    restricted: boolean;
}

function gone(status: string | null | undefined): boolean {
    return (status || '').toUpperCase() === 'DELETED';
}

export function lectureDestinations(input: {
    subjects: readonly LectureTreeSubject[];
    scope: ContentScope;
    batchId: string;
    /** Every batch of the course the user can see. */
    courseBatchIds: readonly string[];
}): LectureDestinations {
    const { scope, batchId } = input;
    const restricted = scope.enabled && scope.restricted;
    const modules: ModuleOption[] = [];
    input.subjects.forEach((subject) => {
        (subject.modules || []).forEach((entry) => {
            const moduleId = entry?.module?.id;
            if (!moduleId || gone(entry.module?.status)) return;
            const lectures = (entry.chapters || [])
                .filter((item) => !!item?.chapter?.id && !gone(item.chapter.status))
                .filter(
                    (item) =>
                        !restricted ||
                        resolveLectureAccess(scope, item.chapter_in_package_sessions) === 'own'
                )
                .slice()
                .sort((a, b) => (a.chapter?.chapter_order ?? 0) - (b.chapter?.chapter_order ?? 0))
                .map((item) => ({
                    chapterId: item.chapter?.id || '',
                    name: item.chapter?.chapter_name || '',
                }));
            modules.push({
                subjectId: subject.id,
                subjectName: isPlaceholderName(subject.name) ? '' : subject.name,
                moduleId,
                moduleName: isPlaceholderName(entry.module?.module_name)
                    ? ''
                    : entry.module?.module_name || '',
                lectures,
            });
        });
    });
    const options = lectureBatchOptions({
        scope,
        currentBatchId: batchId,
        courseBatchIds: input.courseBatchIds,
    });
    const canCreate = !!batchId && (options === null || options.canAdd);
    return {
        modules,
        canCreate,
        newLectureBatchIds: canCreate ? [batchId] : [],
        restricted,
    };
}

/** Finds the subject and module a lecture (chapter) belongs to. */
export function findLecturePlace(
    subjects: readonly LectureTreeSubject[],
    chapterId: string | null | undefined
): { subjectId: string; moduleId: string } | null {
    if (!chapterId) return null;
    for (const subject of subjects) {
        for (const entry of subject.modules || []) {
            const moduleId = entry?.module?.id;
            if (!moduleId) continue;
            if ((entry.chapters || []).some((item) => item?.chapter?.id === chapterId)) {
                return { subjectId: subject.id, moduleId };
            }
        }
    }
    return null;
}

/** "Subject · Module", skipping placeholder names. */
export function moduleLabel(option: ModuleOption, fallback: string): string {
    return [option.subjectName, option.moduleName].filter(Boolean).join(' · ') || fallback;
}
