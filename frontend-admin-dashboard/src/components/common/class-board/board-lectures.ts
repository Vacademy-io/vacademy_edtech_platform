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

/* ── The lecture last added to ─────────────────────────────────────────── */

/** The lecture (chapter) a teacher last put something into, for the one-tap "Add to …". */
export interface LastLecture {
    chapterId: string;
    moduleId: string;
    subjectId: string;
    name: string;
}

/** Kept per batch, on this device. */
export function lastLectureKey(packageSessionId: string): string {
    return `vboard.lastLecture.${packageSessionId || 'none'}`;
}

/** Reads what was stored; anything malformed is "nothing remembered". */
export function readLastLecture(raw: string | null | undefined): LastLecture | null {
    if (!raw) return null;
    let value: unknown;
    try {
        value = JSON.parse(raw);
    } catch (e) {
        return null;
    }
    if (!value || typeof value !== 'object') return null;
    const data = value as Record<string, unknown>;
    const text = (field: unknown) => (typeof field === 'string' ? field : '');
    const chapterId = text(data.chapterId);
    const moduleId = text(data.moduleId);
    const subjectId = text(data.subjectId);
    if (!chapterId || !moduleId || !subjectId) return null;
    return { chapterId, moduleId, subjectId, name: text(data.name) };
}

/**
 * The remembered lecture as it is offered NOW: only when it is still among the
 * lectures this user may write into (it may have been deleted, or the user's
 * access may have changed), with its current name. Null otherwise — the
 * shortcut is then simply not shown.
 */
export function offeredLastLecture(
    last: LastLecture | null,
    modules: readonly ModuleOption[]
): LastLecture | null {
    if (!last) return null;
    for (const module of modules) {
        const lecture = module.lectures.find((item) => item.chapterId === last.chapterId);
        if (lecture) {
            return {
                chapterId: lecture.chapterId,
                moduleId: module.moduleId,
                subjectId: module.subjectId,
                name: lecture.name,
            };
        }
    }
    return null;
}
