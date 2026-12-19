// Destination picker for "Copy to" / "Move to" (slides and chapters).
//
// Replaces the old StudyMaterialDetailsForm cascade, which asked for
// Course → Session → Level → Subject → Module → Chapter unconditionally. That is
// wrong for shallow courses: a `course_depth` 4 course has no real Subject (only
// a hidden "DEFAULT" one), depth 3 has neither Subject nor Module, and depth 2 is
// flat. The old form also read subjects from the global study-library store,
// which on a course-details route holds ONLY the currently-open course — so
// picking any other course left Subject (and everything under it) empty.
//
// This picker fetches the institute-wide study library itself and reveals only
// the levels the target course's depth actually exposes, auto-resolving the
// hidden DEFAULT entities. It also supports multiple destinations: the leaf
// (Chapter, or Module when moving a chapter) is multi-select, and
// "Add another course" stacks destinations across courses.

import { useCallback, useEffect, useMemo, useState } from 'react';
import { useQueries, useQuery } from '@tanstack/react-query';
import { CircleNotch, Plus, Trash } from '@phosphor-icons/react';

import { MyButton } from '@/components/design-system/button';
import {
    SearchableSelect,
    type SearchableSelectOption,
} from '@/components/design-system/searchable-select';
import { MultiSelect } from '@/components/design-system/multi-select';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import {
    useStudyLibraryStore,
    type CourseWithSessionsType,
    type LevelWithDetailsType,
} from '@/stores/study-library/use-study-library-store';
import { fetchStudyLibraryDetails } from '@/routes/study-library/courses/-services/getStudyLibraryDetails';
import { fetchModulesWithChapters } from '@/routes/study-library/courses/-services/getModulesWithChapters';
import type { ModulesWithChapters } from '@/stores/study-library/use-modules-with-chapters-store';

/** One resolved place to copy/move into. */
export interface CopyMoveDestination {
    /** Unique per (leaf entity, batch) — used for dedupe and list keys. */
    key: string;
    packageSessionId: string;
    courseId: string;
    courseName: string;
    subjectId: string;
    moduleId: string;
    /** Empty when the picker's leaf is a module (chapter copy/move). */
    chapterId: string;
    /** Human-readable trail, e.g. "Physics › Kinematics › Chapter 1". */
    label: string;
}

/** Where the copy lands in the destination chapter, and whether learners see it. */
export interface CopyMovePlacement {
    position: 'TOP' | 'BOTTOM';
    slideStatus: 'PUBLISHED' | 'DRAFT';
}

const DEFAULT_PLACEMENT: CopyMovePlacement = { position: 'BOTTOM', slideStatus: 'PUBLISHED' };

interface Props {
    /** Deepest level the caller needs: a chapter for slides, a module for chapters. */
    leaf: 'chapter' | 'module';
    /** Show the position / published-or-draft controls (slide flows only). */
    showPlacementOptions?: boolean;
    submitLabel: string;
    /** Label while the mutations run, e.g. "Copying…". */
    busyLabel?: string;
    isSubmitting?: boolean;
    /**
     * Runs the copy/move. Resolving with an array narrows the picker down to
     * exactly those destinations — callers return the ones that failed so a
     * retry can't duplicate content into the places that already succeeded.
     * Resolve with nothing when the dialog is about to close.
     */
    onSubmit: (
        destinations: CopyMoveDestination[],
        placement: CopyMovePlacement
    ) => void | Promise<void | CopyMoveDestination[]>;
    /**
     * Slide copy: pick many batches of one course at once. The first picked batch
     * is the reference for the module and chapters; every other picked batch gets
     * the chapters with the same names (batches keep their own chapter ids).
     */
    bulkBatches?: boolean;
    /** Extra caption under the destination list (e.g. what "move" to many places means). */
    multiHint?: string;
    /** Caption under the destination list that shows for any selection, one place or many. */
    note?: string;
}

interface Cascade {
    courseId: string;
    sessionId: string;
    levelId: string;
    subjectId: string;
    moduleId: string;
}

const EMPTY_CASCADE: Cascade = {
    courseId: '',
    sessionId: '',
    levelId: '',
    subjectId: '',
    moduleId: '',
};

/** Shallow courses collapse the levels they skip into a placeholder named "DEFAULT". */
const isDefaultName = (name: string | undefined) => (name ?? '').trim().toUpperCase() === 'DEFAULT';

const sameName = (a?: string | null, b?: string | null) =>
    (a ?? '').trim().toLowerCase() === (b ?? '').trim().toLowerCase();

const levelHasTeacher = (level: LevelWithDetailsType, teacherId: string) =>
    !!level.instructors?.some((i) => i.id === teacherId);

const ALL_TEACHERS = '__all__';
const batchKeyOf = (sessionId: string, levelId: string) => `${sessionId}::${levelId}`;

const toOptions = <T,>(
    items: T[],
    value: (t: T) => string,
    label: (t: T) => string
): SearchableSelectOption[] => items.map((t) => ({ value: value(t), label: label(t) }));

/**
 * Picks the entity for a level the user should not have to choose:
 * the only option, or — when the course's depth hides this level — the DEFAULT one.
 * Returns undefined when the choice is genuinely ambiguous, so the caller shows the field.
 */
const resolveHidden = <T,>(
    hiddenByDepth: boolean,
    items: T[],
    name: (t: T) => string
): T | undefined => {
    if (items.length === 1) return items[0];
    if (!hiddenByDepth) return undefined;
    return items.find((item) => isDefaultName(name(item)));
};

/** Names of levels the course doesn't expose are noise in the destination trail. */
const buildLabel = (parts: Array<string | undefined>) =>
    parts.filter((p) => p && !isDefaultName(p)).join(' › ');

export const CopyMoveDestinationPicker = ({
    leaf,
    showPlacementOptions,
    submitLabel,
    busyLabel,
    isSubmitting,
    onSubmit,
    bulkBatches,
    multiHint,
    note,
}: Props) => {
    const courseTerm = getTerminology(ContentTerms.Course, SystemTerms.Course);
    const sessionTerm = getTerminology(ContentTerms.Session, SystemTerms.Session);
    const levelTerm = getTerminology(ContentTerms.Level, SystemTerms.Level);
    const subjectTerm = getTerminology(ContentTerms.Subject, SystemTerms.Subject);
    const moduleTerm = getTerminology(ContentTerms.Module, SystemTerms.Module);
    const chapterTerm = getTerminology(ContentTerms.Chapter, SystemTerms.Chapter);
    const leafTerm = leaf === 'chapter' ? chapterTerm : moduleTerm;

    const getPackageSessionId = useInstituteDetailsStore((s) => s.getPackageSessionId);
    const storeLibrary = useStudyLibraryStore((s) => s.studyLibraryData);

    const [sel, setSel] = useState<Cascade>(EMPTY_CASCADE);
    const [leafIds, setLeafIds] = useState<string[]>([]);
    const [added, setAdded] = useState<CopyMoveDestination[]>([]);
    const [placement, setPlacement] = useState<CopyMovePlacement>(DEFAULT_PLACEMENT);
    const [teacherId, setTeacherId] = useState('');
    // Bulk mode: every picked batch as "sessionId::levelId", in the order picked.
    const [batchKeys, setBatchKeys] = useState<string[]>([]);
    const bulk = !!bulkBatches && leaf === 'chapter';
    // Per extra batch: what the admin changed from the by-name default.
    const [batchOverrides, setBatchOverrides] = useState<
        Record<string, { moduleId: string; chapterIds: string[] }>
    >({});

    // Institute-wide library, fetched under its own key so the page's
    // course-scoped `studyLibraryData` (and the breadcrumbs reading it) is left
    // untouched while this dialog is open.
    const libraryQuery = useQuery<CourseWithSessionsType[]>({
        queryKey: ['COPY_MOVE_STUDY_LIBRARY'],
        queryFn: fetchStudyLibraryDetails,
        staleTime: 5 * 60 * 1000,
    });
    const courses = useMemo<CourseWithSessionsType[]>(
        () => (libraryQuery.data?.length ? libraryQuery.data : storeLibrary ?? []),
        [libraryQuery.data, storeLibrary]
    );

    const teacherOptions = useMemo<SearchableSelectOption[]>(() => {
        const byId = new Map<string, string>();
        courses.forEach((c) =>
            c.sessions.forEach((s) =>
                s.level_with_details.forEach((l) =>
                    l.instructors?.forEach((i) => {
                        if (i.id && !byId.has(i.id)) byId.set(i.id, i.full_name || 'Unnamed');
                    })
                )
            )
        );
        return [...byId.entries()]
            .map(([value, label]) => ({ value, label }))
            .sort((a, b) => a.label.localeCompare(b.label));
    }, [courses]);

    // With a teacher picked, only the courses / batches that teacher is assigned to remain.
    const visibleCourses = useMemo(
        () =>
            teacherId
                ? courses.filter((c) =>
                      c.sessions.some((s) =>
                          s.level_with_details.some((l) => levelHasTeacher(l, teacherId))
                      )
                  )
                : courses,
        [courses, teacherId]
    );

    const selectedCourse = courses.find((c) => c.course.id === sel.courseId) ?? null;
    const depth = selectedCourse?.course.course_depth ?? null;
    const sessions = useMemo(() => {
        const all = selectedCourse?.sessions ?? [];
        return teacherId
            ? all.filter((s) => s.level_with_details.some((l) => levelHasTeacher(l, teacherId)))
            : all;
    }, [selectedCourse, teacherId]);
    const selectedSession = sessions.find((s) => s.session_dto.id === sel.sessionId) ?? null;
    const levels = useMemo(() => {
        const all = selectedSession?.level_with_details ?? [];
        return teacherId ? all.filter((l) => levelHasTeacher(l, teacherId)) : all;
    }, [selectedSession, teacherId]);
    const selectedLevel = levels.find((l) => l.id === sel.levelId) ?? null;
    const subjects = selectedLevel?.subjects ?? [];

    const resolvePackageSessionId = useCallback(
        (sessionId: string, levelId: string) => {
            if (!sel.courseId || !sessionId || !levelId) return null;
            const fromInstitute = getPackageSessionId({
                courseId: sel.courseId,
                sessionId,
                levelId,
            });
            if (fromInstitute) return fromInstitute;
            return (
                selectedCourse?.package_sessions?.find(
                    (ps) => ps.level.id === levelId && ps.session.id === sessionId
                )?.id ?? null
            );
        },
        [sel.courseId, getPackageSessionId, selectedCourse]
    );
    const packageSessionId = useMemo(
        () => resolvePackageSessionId(sel.sessionId, sel.levelId),
        [resolvePackageSessionId, sel.sessionId, sel.levelId]
    );

    const modulesQuery = useQuery<ModulesWithChapters[]>({
        queryKey: ['COPY_MOVE_MODULES_WITH_CHAPTERS', sel.subjectId, packageSessionId],
        queryFn: () => fetchModulesWithChapters(sel.subjectId, packageSessionId ?? ''),
        enabled: !!sel.subjectId && !!packageSessionId,
        // Always refetch when the picker opens: a module added to the target a
        // moment ago must show up. Cached data still renders while it refetches.
        staleTime: 0,
    });
    const modules = useMemo(() => modulesQuery.data ?? [], [modulesQuery.data]);
    const selectedModule = modules.find((m) => m.module.id === sel.moduleId) ?? null;
    const chapters = selectedModule?.chapters ?? [];

    // Which structural levels this course actually exposes. depth 5 = the full
    // Subject → Module → Chapter tree, 4 drops Subject, 3 also drops Module,
    // 2 is flat (slides sit in a DEFAULT chapter).
    const subjectHiddenByDepth = depth != null && depth < 5;
    const moduleHiddenByDepth = depth != null && depth < 4;
    const chapterHiddenByDepth = depth != null && depth < 3;

    const resolvedSubject = useMemo(
        () => resolveHidden(subjectHiddenByDepth, subjects, (s) => s.subject_name),
        [subjectHiddenByDepth, subjects]
    );
    // As an ancestor (slide flows) a single module is auto-picked; as the leaf
    // (chapter flows) it stays visible unless the course's depth hides it.
    const resolvedModule = useMemo(
        () =>
            leaf === 'chapter'
                ? resolveHidden(moduleHiddenByDepth, modules, (m) => m.module.module_name)
                : moduleHiddenByDepth
                  ? modules.find((m) => isDefaultName(m.module.module_name)) ??
                    (modules.length === 1 ? modules[0] : undefined)
                  : undefined,
        [leaf, moduleHiddenByDepth, modules]
    );
    const resolvedChapter = useMemo(
        () =>
            leaf === 'chapter' && chapterHiddenByDepth
                ? chapters.find((c) => isDefaultName(c.chapter.chapter_name)) ??
                  (chapters.length === 1 ? chapters[0] : undefined)
                : undefined,
        [leaf, chapterHiddenByDepth, chapters]
    );

    // Hidden only when there is exactly one option (auto-picked below). A course
    // with none stays visible and empty rather than dead-ending the cascade.
    const showSession = !!sel.courseId && sessions.length !== 1;
    const showLevel = !!sel.sessionId && levels.length !== 1;
    // Gated on the level: until a batch is picked there is no subject list to
    // judge, and a field that appears only to vanish once it resolves is noise.
    const showSubject = !!sel.levelId && !resolvedSubject;
    const showModuleField = leaf === 'chapter' && !!sel.subjectId && !resolvedModule;
    const showLeafField = leaf === 'chapter' ? !resolvedChapter : !resolvedModule;

    // A level with exactly one option is auto-picked rather than asked for — but
    // it still gets a read-only row so the destination is never a mystery (a
    // subject with a single module used to jump straight to Chapter with no sign
    // of which module was chosen). Only the DEFAULT placeholders that shallow
    // courses collapse into stay hidden: naming them would confuse, not inform.
    const fixedSubjectName =
        !showSubject && resolvedSubject && !isDefaultName(resolvedSubject.subject_name)
            ? resolvedSubject.subject_name
            : null;
    const fixedModuleName =
        leaf === 'chapter' &&
        !showModuleField &&
        resolvedModule &&
        !isDefaultName(resolvedModule.module.module_name)
            ? resolvedModule.module.module_name
            : null;

    // Auto-advance through every level the user doesn't need to choose.
    useEffect(() => {
        if (!sel.courseId) return;
        if (!sel.sessionId) {
            if (bulk) return;
            const only = sessions.length === 1 ? sessions[0] : undefined;
            if (only)
                setSel((s) => ({
                    ...s,
                    sessionId: only.session_dto.id,
                    levelId: '',
                    subjectId: '',
                    moduleId: '',
                }));
            return;
        }
        if (!sel.levelId) {
            if (bulk) return;
            const only = levels.length === 1 ? levels[0] : undefined;
            if (only) setSel((s) => ({ ...s, levelId: only.id, subjectId: '', moduleId: '' }));
            return;
        }
        if (!sel.subjectId) {
            if (resolvedSubject)
                setSel((s) => ({ ...s, subjectId: resolvedSubject.id, moduleId: '' }));
            return;
        }
        if (leaf === 'chapter' && !sel.moduleId && resolvedModule) {
            setSel((s) => ({ ...s, moduleId: resolvedModule.module.id }));
        }
    }, [sel, sessions, levels, resolvedSubject, resolvedModule, leaf, bulk]);

    // Leaf levels the course's depth hides (a flat course's DEFAULT chapter, a
    // depth-3 course's DEFAULT module) are selected for the user.
    useEffect(() => {
        if (leaf === 'chapter' && resolvedChapter) {
            setLeafIds([resolvedChapter.chapter.id]);
        } else if (leaf === 'module' && resolvedModule) {
            setLeafIds([resolvedModule.module.id]);
        }
    }, [leaf, resolvedChapter, resolvedModule]);

    const setCourse = (courseId: string) => {
        setSel({ ...EMPTY_CASCADE, courseId });
        setLeafIds([]);
        setBatchKeys([]);
        setBatchOverrides({});
    };
    const setTeacher = (value: string) => {
        setTeacherId(value === ALL_TEACHERS ? '' : value);
        setSel(EMPTY_CASCADE);
        setLeafIds([]);
        setBatchKeys([]);
        setBatchOverrides({});
    };
    const setSession = (sessionId: string) => {
        setSel((s) => ({ ...s, sessionId, levelId: '', subjectId: '', moduleId: '' }));
        setLeafIds([]);
    };
    const setLevel = (levelId: string) => {
        setSel((s) => ({ ...s, levelId, subjectId: '', moduleId: '' }));
        setLeafIds([]);
    };
    const setSubject = (subjectId: string) => {
        setSel((s) => ({ ...s, subjectId, moduleId: '' }));
        setLeafIds([]);
    };
    const setModule = (moduleId: string) => {
        setSel((s) => ({ ...s, moduleId }));
        setLeafIds([]);
    };

    const currentDestinations = useMemo<CopyMoveDestination[]>(() => {
        if (!packageSessionId || !sel.subjectId || leafIds.length === 0) return [];
        const courseName = selectedCourse?.course.package_name ?? courseTerm;
        const batchTrail = bulk
            ? [
                  selectedSession?.session_dto.session_name,
                  (selectedSession?.level_with_details.length ?? 0) > 1
                      ? selectedLevel?.name
                      : undefined,
              ]
            : [
                  showSession ? selectedSession?.session_dto.session_name : undefined,
                  showLevel ? selectedLevel?.name : undefined,
              ];
        const subjectName = subjects.find((s) => s.id === sel.subjectId)?.subject_name;

        if (leaf === 'module') {
            return leafIds.flatMap((moduleId) => {
                const moduleEntry = modules.find((m) => m.module.id === moduleId);
                if (!moduleEntry) return [];
                return [
                    {
                        key: `${moduleId}::${packageSessionId}`,
                        packageSessionId,
                        courseId: sel.courseId,
                        courseName,
                        subjectId: sel.subjectId,
                        moduleId,
                        chapterId: '',
                        label: buildLabel([
                            courseName,
                            ...batchTrail,
                            subjectName,
                            moduleEntry.module.module_name,
                        ]),
                    },
                ];
            });
        }

        if (!sel.moduleId) return [];
        return leafIds.flatMap((chapterId) => {
            const chapterEntry = chapters.find((c) => c.chapter.id === chapterId);
            if (!chapterEntry) return [];
            return [
                {
                    key: `${chapterId}::${packageSessionId}`,
                    packageSessionId,
                    courseId: sel.courseId,
                    courseName,
                    subjectId: sel.subjectId,
                    moduleId: sel.moduleId,
                    chapterId,
                    label: buildLabel([
                        courseName,
                        ...batchTrail,
                        subjectName,
                        selectedModule?.module.module_name,
                        chapterEntry.chapter.chapter_name,
                    ]),
                },
            ];
        });
    }, [
        packageSessionId,
        sel,
        leafIds,
        leaf,
        selectedCourse,
        selectedSession,
        selectedLevel,
        showSession,
        showLevel,
        subjects,
        modules,
        chapters,
        selectedModule,
        courseTerm,
        bulk,
    ]);

    // ---- Bulk: the other picked batches, matched to the reference by name ----
    const batchOptions = useMemo<SearchableSelectOption[]>(
        () =>
            sessions.flatMap((s) => {
                const lv = teacherId
                    ? s.level_with_details.filter((l) => levelHasTeacher(l, teacherId))
                    : s.level_with_details;
                return lv.map((l) => ({
                    value: batchKeyOf(s.session_dto.id, l.id),
                    label:
                        lv.length > 1
                            ? `${s.session_dto.session_name} · ${l.name}`
                            : s.session_dto.session_name,
                }));
            }),
        [sessions, teacherId]
    );

    const applyBatchKeys = (keys: string[]) => {
        const prevRef = batchKeys[0];
        setBatchKeys(keys);
        if (keys[0] === prevRef) return;
        // The first picked batch drives the module / chapter pickers; a different
        // reference means those lists are stale.
        const [sessionId = '', levelId = ''] = (keys[0] ?? '').split('::');
        setSel((cur) => ({ ...cur, sessionId, levelId, subjectId: '', moduleId: '' }));
        setLeafIds([]);
    };

    // A course with exactly one batch: pick it for the user.
    useEffect(() => {
        if (!bulk || !sel.courseId || batchKeys.length > 0 || batchOptions.length !== 1) return;
        const key = batchOptions[0]!.value;
        const [sessionId = '', levelId = ''] = key.split('::');
        setBatchKeys([key]);
        setSel((cur) => ({ ...cur, sessionId, levelId, subjectId: '', moduleId: '' }));
    }, [bulk, sel.courseId, batchKeys.length, batchOptions]);

    const referenceSubjectName = subjects.find((s) => s.id === sel.subjectId)?.subject_name;
    const referenceModuleName = selectedModule?.module.module_name;
    const referenceChapterNames = useMemo(
        () =>
            leafIds
                .map((id) => chapters.find((c) => c.chapter.id === id)?.chapter.chapter_name)
                .filter((n): n is string => !!n),
        [leafIds, chapters]
    );
    const extraBatches = bulk
        ? batchKeys.slice(1).flatMap((key) => {
              const [sessionId = '', levelId = ''] = key.split('::');
              const session = sessions.find((s) => s.session_dto.id === sessionId);
              const level = session?.level_with_details.find((l) => l.id === levelId);
              if (!session || !level) return [];
              const subject =
                  level.subjects.find((s) => s.id === sel.subjectId) ??
                  resolveHidden(subjectHiddenByDepth, level.subjects, (s) => s.subject_name) ??
                  level.subjects.find((s) => sameName(s.subject_name, referenceSubjectName));
              return [
                  {
                      key,
                      session,
                      level,
                      subject,
                      psId: resolvePackageSessionId(sessionId, levelId),
                      label:
                          session.level_with_details.length > 1
                              ? `${session.session_dto.session_name} · ${level.name}`
                              : session.session_dto.session_name,
                  },
              ];
          })
        : [];

    // Same query key as the reference batch's modules, so results are shared.
    const extraQueries = useQueries({
        queries: extraBatches.map((b) => ({
            queryKey: ['COPY_MOVE_MODULES_WITH_CHAPTERS', b.subject?.id ?? '', b.psId ?? ''],
            queryFn: (): Promise<ModulesWithChapters[]> =>
                fetchModulesWithChapters(b.subject?.id ?? '', b.psId ?? ''),
            enabled: bulk && !!sel.subjectId && !!b.subject && !!b.psId,
            staleTime: 60 * 1000,
        })),
    });

    // Each extra batch starts with the module / chapters that carry the same names
    // as the reference batch; the admin can change any of them per batch.
    const extraRows = extraBatches.map((b, i) => {
        const q = extraQueries[i];
        const modules = q?.data ?? [];
        const override = batchOverrides[b.key];
        const defaultModule = modules.find((m) =>
            sameName(m.module.module_name, referenceModuleName)
        );
        const moduleId =
            override?.moduleId ??
            defaultModule?.module.id ??
            (modules.length === 1 ? modules[0]!.module.id : '');
        const mod = modules.find((m) => m.module.id === moduleId) ?? null;
        const defaultChapterIds = mod
            ? referenceChapterNames.flatMap((name) => {
                  const ch = mod.chapters.find((c) => sameName(c.chapter.chapter_name, name));
                  return ch ? [ch.chapter.id] : [];
              })
            : [];
        return {
            b,
            modules,
            mod,
            moduleId,
            chapterIds: override ? override.chapterIds : defaultChapterIds,
            loading: !!b.subject && !!b.psId && (!q || q.isPending),
            failed: !!q?.isError,
        };
    });

    const setRowModule = (key: string, moduleId: string) =>
        setBatchOverrides((prev) => ({ ...prev, [key]: { moduleId, chapterIds: [] } }));
    const setRowChapters = (key: string, moduleId: string, chapterIds: string[]) =>
        setBatchOverrides((prev) => ({ ...prev, [key]: { moduleId, chapterIds } }));

    const bulkResult = (() => {
        const destinations: CopyMoveDestination[] = [];
        const skipped: string[] = [];
        let pending = 0;
        if (!bulk) return { destinations, skipped, pending };
        const courseName = selectedCourse?.course.package_name ?? courseTerm;
        extraRows.forEach(({ b, mod, chapterIds, loading, failed }) => {
            if (!b.psId || !b.subject) {
                skipped.push(`${b.label} (no ${subjectTerm.toLowerCase()})`);
                return;
            }
            if (loading) {
                pending += 1;
                return;
            }
            if (failed || !mod) {
                skipped.push(`${b.label} (no ${moduleTerm.toLowerCase()} chosen)`);
                return;
            }
            if (chapterIds.length === 0) {
                skipped.push(`${b.label} (none selected)`);
                return;
            }
            chapterIds.forEach((chapterId) => {
                const ch = mod.chapters.find((c) => c.chapter.id === chapterId);
                if (!ch) return;
                destinations.push({
                    key: `${ch.chapter.id}::${b.psId}`,
                    packageSessionId: b.psId as string,
                    courseId: sel.courseId,
                    courseName,
                    subjectId: b.subject!.id,
                    moduleId: mod.module.id,
                    chapterId: ch.chapter.id,
                    label: buildLabel([
                        courseName,
                        b.session.session_dto.session_name,
                        b.session.level_with_details.length > 1 ? b.level.name : undefined,
                        b.subject!.subject_name,
                        mod.module.module_name,
                        ch.chapter.chapter_name,
                    ]),
                });
            });
        });
        return { destinations, skipped, pending };
    })();

    const selectionDestinations = [...currentDestinations, ...bulkResult.destinations];

    const combined: CopyMoveDestination[] = (() => {
        const all = [...selectionDestinations, ...added];
        return all.filter((d, i) => all.findIndex((x) => x.key === d.key) === i);
    })();

    const addCurrentAndReset = () => {
        if (currentDestinations.length === 0 || bulkResult.pending > 0) return;
        setAdded((prev) => {
            const next = [...prev];
            selectionDestinations.forEach((d) => {
                if (!next.some((x) => x.key === d.key)) next.push(d);
            });
            return next;
        });
        setSel(EMPTY_CASCADE);
        setLeafIds([]);
        setBatchKeys([]);
        setBatchOverrides({});
    };

    const removeDestination = (key: string) =>
        setAdded((prev) => prev.filter((d) => d.key !== key));

    // Every picked batch needs at least one chapter: nothing is dropped silently.
    const canSubmit =
        combined.length > 0 &&
        !isSubmitting &&
        bulkResult.pending === 0 &&
        bulkResult.skipped.length === 0;

    const handleSubmit = async () => {
        const retryable = await onSubmit(combined, placement);
        // Partial failure: keep only what didn't land, so pressing the button
        // again doesn't copy a second time into the destinations that worked.
        if (Array.isArray(retryable) && retryable.length > 0) {
            setAdded(retryable);
            setSel(EMPTY_CASCADE);
            setLeafIds([]);
            setBatchKeys([]);
        }
    };

    // Module + chapter pickers of the reference (first) batch.
    const referenceFields = (
        <>
            {fixedModuleName && <FixedField label={moduleTerm} value={fixedModuleName} />}

            {showModuleField && (
                <CascadeField
                    label={moduleTerm}
                    placeholder={
                        modulesQuery.isLoading ? 'Loading…' : `Select ${moduleTerm.toLowerCase()}`
                    }
                    value={sel.moduleId}
                    onChange={setModule}
                    disabled={!sel.subjectId || modulesQuery.isLoading}
                    options={toOptions(
                        modules,
                        (m) => m.module.id,
                        (m) => m.module.module_name
                    )}
                />
            )}

            {showLeafField && (
                <div className="flex w-full flex-col gap-1.5 sm:col-span-2">
                    <label className="text-body font-medium text-neutral-600">
                        {leafTerm}
                        <span className="text-danger-600">*</span>
                        <span className="ms-1 text-caption font-normal text-neutral-400">
                            (select one or more)
                        </span>
                    </label>
                    {modulesQuery.isLoading && sel.subjectId ? (
                        <span className="flex h-10 items-center gap-2 rounded-md border border-neutral-200 bg-white px-3 text-body text-neutral-400">
                            <CircleNotch className="size-4 animate-spin" />
                            Loading {leafTerm.toLowerCase()}s…
                        </span>
                    ) : (
                        <MultiSelect
                            options={
                                leaf === 'chapter'
                                    ? chapters.map((c) => ({
                                          value: c.chapter.id,
                                          label: c.chapter.chapter_name,
                                      }))
                                    : modules.map((m) => ({
                                          value: m.module.id,
                                          label: m.module.module_name,
                                      }))
                            }
                            selected={leafIds}
                            onChange={setLeafIds}
                            placeholder={`Select ${leafTerm.toLowerCase()}(s)`}
                            disabled={leaf === 'chapter' ? !sel.moduleId : !sel.subjectId}
                            // See CascadeField: inline so the list scrolls inside the dialog.
                            portal={false}
                        />
                    )}
                </div>
            )}
        </>
    );

    return (
        <div className="flex flex-col gap-5">
            {/* Two columns from sm up so the cascade stays short enough to fit
                without scrolling; single column on phones. */}
            <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                {teacherOptions.length > 0 && (
                    <CascadeField
                        label="Teacher"
                        optional
                        placeholder="All teachers"
                        value={teacherId || ALL_TEACHERS}
                        onChange={setTeacher}
                        options={[
                            { value: ALL_TEACHERS, label: 'All teachers' },
                            ...teacherOptions,
                        ]}
                    />
                )}

                <CascadeField
                    label={courseTerm}
                    placeholder={
                        libraryQuery.isLoading ? 'Loading…' : `Select ${courseTerm.toLowerCase()}`
                    }
                    value={sel.courseId}
                    onChange={setCourse}
                    disabled={libraryQuery.isLoading || visibleCourses.length === 0}
                    options={toOptions(
                        visibleCourses,
                        (c) => c.course.id,
                        (c) => c.course.package_name
                    )}
                />

                {!libraryQuery.isLoading && courses.length === 0 && (
                    <p className="text-caption text-danger-600 sm:col-span-2">
                        Couldn&apos;t load {courseTerm.toLowerCase()}s. Close this dialog and try
                        again.
                    </p>
                )}

                {bulk && !!sel.courseId && (
                    <div className="flex w-full flex-col gap-1.5 sm:col-span-2">
                        <div className="flex flex-wrap items-center justify-between gap-2">
                            <label className="text-body font-medium text-neutral-600">
                                {sessionTerm}
                                <span className="text-danger-600">*</span>
                                <span className="ms-1 text-caption font-normal text-neutral-400">
                                    (select one or more)
                                </span>
                            </label>
                            <span className="flex items-center gap-3 text-caption">
                                <button
                                    type="button"
                                    className="text-primary-500 hover:underline disabled:text-neutral-300 disabled:no-underline"
                                    disabled={batchOptions.length === 0}
                                    onClick={() => applyBatchKeys(batchOptions.map((o) => o.value))}
                                >
                                    Select all {batchOptions.length}
                                    {teacherId ? ' of this teacher' : ''}
                                </button>
                                <button
                                    type="button"
                                    className="text-neutral-500 hover:underline disabled:text-neutral-300 disabled:no-underline"
                                    disabled={batchKeys.length === 0}
                                    onClick={() => applyBatchKeys([])}
                                >
                                    Clear
                                </button>
                            </span>
                        </div>
                        <MultiSelect
                            options={batchOptions}
                            selected={batchKeys}
                            onChange={applyBatchKeys}
                            placeholder={`Select ${sessionTerm.toLowerCase()}(s)`}
                            checkboxes
                            // See CascadeField: inline so the list scrolls inside the dialog.
                            portal={false}
                        />
                        {batchKeys.length > 1 && (
                            <p className="text-caption text-neutral-500">
                                Every one gets its own {chapterTerm.toLowerCase()} picker below.
                                Pick them for the first one, the others start with the same names
                                and can be changed where they differ.
                            </p>
                        )}
                    </div>
                )}

                {showSession && !bulk && (
                    <CascadeField
                        label={sessionTerm}
                        placeholder={`Select ${sessionTerm.toLowerCase()}`}
                        value={sel.sessionId}
                        onChange={setSession}
                        options={toOptions(
                            sessions,
                            (s) => s.session_dto.id,
                            (s) => s.session_dto.session_name
                        )}
                    />
                )}

                {showLevel && !bulk && (
                    <CascadeField
                        label={levelTerm}
                        placeholder={`Select ${levelTerm.toLowerCase()}`}
                        value={sel.levelId}
                        onChange={setLevel}
                        disabled={!sel.sessionId}
                        options={toOptions(
                            levels,
                            (l) => l.id,
                            (l) => l.name
                        )}
                    />
                )}

                {showSubject && (
                    <CascadeField
                        label={subjectTerm}
                        placeholder={`Select ${subjectTerm.toLowerCase()}`}
                        value={sel.subjectId}
                        onChange={setSubject}
                        disabled={!sel.levelId}
                        options={toOptions(
                            subjects,
                            (s) => s.id,
                            (s) => s.subject_name
                        )}
                    />
                )}

                {fixedSubjectName && <FixedField label={subjectTerm} value={fixedSubjectName} />}

                {bulk ? (
                    <div className="flex flex-col gap-2 rounded-md border border-neutral-200 p-3 sm:col-span-2">
                        <span
                            className="truncate text-body font-medium text-neutral-700"
                            title={batchOptions.find((o) => o.value === batchKeys[0])?.label}
                        >
                            {batchOptions.find((o) => o.value === batchKeys[0])?.label ??
                                `Select a ${sessionTerm.toLowerCase()} above`}
                        </span>
                        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                            {referenceFields}
                        </div>
                    </div>
                ) : (
                    referenceFields
                )}

                {bulk &&
                    extraRows.map((row) => (
                        <div
                            key={row.b.key}
                            className="flex flex-col gap-2 rounded-md border border-neutral-200 p-3 sm:col-span-2"
                        >
                            <div className="flex items-center justify-between gap-2">
                                <span
                                    className="min-w-0 truncate text-body font-medium text-neutral-700"
                                    title={row.b.label}
                                >
                                    {row.b.label}
                                </span>
                                <button
                                    type="button"
                                    onClick={() =>
                                        applyBatchKeys(batchKeys.filter((k) => k !== row.b.key))
                                    }
                                    className="shrink-0 text-neutral-400 transition-colors hover:text-danger-600"
                                    aria-label="Remove this batch"
                                    title="Remove this batch"
                                >
                                    <Trash className="size-4" />
                                </button>
                            </div>
                            {!row.b.subject ? (
                                <p className="text-caption text-warning-600">
                                    No {subjectTerm.toLowerCase()} found here. Remove this batch to
                                    continue.
                                </p>
                            ) : row.loading ? (
                                <span className="flex items-center gap-2 text-caption text-neutral-500">
                                    <CircleNotch className="size-3.5 animate-spin" />
                                    Loading {chapterTerm.toLowerCase()}…
                                </span>
                            ) : row.failed ? (
                                <p className="text-caption text-danger-600">
                                    Couldn&apos;t load this one. Remove this batch to continue.
                                </p>
                            ) : (
                                <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                                    {row.modules.length > 1 && (
                                        <CascadeField
                                            label={moduleTerm}
                                            placeholder={`Select ${moduleTerm.toLowerCase()}`}
                                            value={row.moduleId}
                                            onChange={(v) => setRowModule(row.b.key, v)}
                                            options={toOptions(
                                                row.modules,
                                                (m) => m.module.id,
                                                (m) => m.module.module_name
                                            )}
                                        />
                                    )}
                                    <div
                                        className={`flex w-full flex-col gap-1.5 ${
                                            row.modules.length > 1 ? '' : 'sm:col-span-2'
                                        }`}
                                    >
                                        <label className="text-body font-medium text-neutral-600">
                                            {chapterTerm}
                                            <span className="text-danger-600">*</span>
                                            <span className="ms-1 text-caption font-normal text-neutral-400">
                                                (select one or more)
                                            </span>
                                        </label>
                                        <MultiSelect
                                            options={(row.mod?.chapters ?? []).map((c) => ({
                                                value: c.chapter.id,
                                                label: c.chapter.chapter_name,
                                            }))}
                                            selected={row.chapterIds}
                                            onChange={(ids) =>
                                                setRowChapters(row.b.key, row.moduleId, ids)
                                            }
                                            placeholder={`Select ${chapterTerm.toLowerCase()}`}
                                            disabled={!row.mod}
                                            portal={false}
                                        />
                                        {row.mod && row.chapterIds.length === 0 && (
                                            <p className="text-caption text-warning-600">
                                                Pick a {chapterTerm.toLowerCase()}, or remove this
                                                batch.
                                            </p>
                                        )}
                                    </div>
                                </div>
                            )}
                        </div>
                    ))}
            </div>

            <div className="flex flex-col gap-2 border-t border-neutral-100 pt-4">
                <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className="text-body font-semibold text-neutral-700">
                        {combined.length > 0
                            ? `${submitLabel} to ${combined.length} ${
                                  combined.length === 1 ? 'location' : 'locations'
                              }`
                            : `Select a ${leafTerm.toLowerCase()} above`}
                    </span>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        disable={currentDestinations.length === 0}
                        onClick={addCurrentAndReset}
                    >
                        <Plus className="mr-1 size-3.5" />
                        Add another {courseTerm.toLowerCase()}
                    </MyButton>
                </div>

                {combined.length > 0 && (
                    <div className="flex max-h-40 flex-col gap-1.5 overflow-y-auto">
                        {combined.map((d) => {
                            const isAdded = added.some((x) => x.key === d.key);
                            return (
                                <div
                                    key={d.key}
                                    className="flex items-center justify-between gap-2 rounded-md border border-primary-100 bg-primary-50/40 px-3 py-1.5"
                                >
                                    <span className="min-w-0 truncate text-body text-neutral-700">
                                        {d.label}
                                    </span>
                                    {isAdded ? (
                                        <button
                                            type="button"
                                            onClick={() => removeDestination(d.key)}
                                            className="shrink-0 text-neutral-400 transition-colors hover:text-danger-600"
                                            aria-label="Remove destination"
                                        >
                                            <Trash className="size-4" />
                                        </button>
                                    ) : (
                                        <span className="shrink-0 text-caption text-neutral-400">
                                            from selection
                                        </span>
                                    )}
                                </div>
                            );
                        })}
                    </div>
                )}

                {bulkResult.pending > 0 && (
                    <p className="flex items-center gap-2 text-caption text-neutral-500">
                        <CircleNotch className="size-3.5 animate-spin" />
                        Checking {bulkResult.pending} more {sessionTerm.toLowerCase()}(s)…
                    </p>
                )}
                {bulkResult.skipped.length > 0 && (
                    <p className="text-caption text-warning-600">
                        {bulkResult.skipped.length} still need a {chapterTerm.toLowerCase()}. Pick
                        one or remove the batch: {bulkResult.skipped.slice(0, 3).join('; ')}
                        {bulkResult.skipped.length > 3
                            ? ` and ${bulkResult.skipped.length - 3} more`
                            : ''}
                    </p>
                )}

                {multiHint && combined.length > 1 && (
                    <p className="text-caption text-neutral-500">{multiHint}</p>
                )}
                {note && <p className="text-caption text-neutral-500">{note}</p>}
            </div>

            {showPlacementOptions && (
                <div className="flex flex-col gap-3 border-t border-neutral-100 pt-4 sm:flex-row sm:flex-wrap sm:gap-6">
                    <ChoiceRow
                        label="Position"
                        value={placement.position}
                        options={[
                            {
                                value: 'BOTTOM',
                                label: `End of ${getTerminology(ContentTerms.Chapters, SystemTerms.Chapters).toLocaleLowerCase()}`,
                            },
                            { value: 'TOP', label: 'Beginning' },
                        ]}
                        onChange={(position) =>
                            setPlacement((p) => ({
                                ...p,
                                position: position as CopyMovePlacement['position'],
                            }))
                        }
                    />
                    <ChoiceRow
                        label="Save as"
                        value={placement.slideStatus}
                        options={[
                            { value: 'PUBLISHED', label: 'Published' },
                            { value: 'DRAFT', label: 'Draft' },
                        ]}
                        onChange={(slideStatus) =>
                            setPlacement((p) => ({
                                ...p,
                                slideStatus: slideStatus as CopyMovePlacement['slideStatus'],
                            }))
                        }
                    />
                </div>
            )}

            <MyButton
                type="button"
                buttonType="primary"
                layoutVariant="default"
                scale="large"
                className="w-full"
                disable={!canSubmit}
                onClick={() => void handleSubmit()}
            >
                {isSubmitting ? busyLabel ?? 'Working…' : submitLabel}
            </MyButton>
        </div>
    );
};

function CascadeField({
    label,
    placeholder,
    options,
    value,
    onChange,
    disabled,
    optional,
}: {
    label: string;
    placeholder: string;
    options: SearchableSelectOption[];
    value: string;
    onChange: (v: string) => void;
    disabled?: boolean;
    optional?: boolean;
}) {
    return (
        <div className="flex w-full flex-col gap-1.5">
            <label className="text-body font-medium text-neutral-600">
                {label}
                {!optional && <span className="text-danger-600">*</span>}
            </label>
            <SearchableSelect
                options={options}
                value={value}
                onChange={onChange}
                placeholder={placeholder}
                searchPlaceholder={`Search ${label.toLowerCase()}…`}
                emptyText="No matches"
                disabled={disabled}
                // Inline, not portalled: this lives inside a modal dialog, where
                // react-remove-scroll would otherwise block scrolling the list.
                portal={false}
            />
        </div>
    );
}

/** A level that had only one option: shown, not asked for. */
function FixedField({ label, value }: { label: string; value: string }) {
    return (
        <div className="flex w-full flex-col gap-1.5">
            <label className="text-body font-medium text-neutral-600">{label}</label>
            <span className="flex h-10 items-center truncate rounded-md border border-neutral-200 bg-neutral-50 px-3 text-body text-neutral-600">
                {value}
            </span>
        </div>
    );
}

/** Two-option segmented choice built from the canonical button. */
function ChoiceRow({
    label,
    value,
    options,
    onChange,
}: {
    label: string;
    value: string;
    options: Array<{ value: string; label: string }>;
    onChange: (value: string) => void;
}) {
    return (
        <div className="flex flex-col gap-1.5">
            <span className="text-caption font-medium text-neutral-600">{label}</span>
            <div className="flex flex-wrap items-center gap-2">
                {options.map((option) => (
                    <MyButton
                        key={option.value}
                        type="button"
                        buttonType={value === option.value ? 'primary' : 'secondary'}
                        scale="medium"
                        onClick={() => onChange(option.value)}
                    >
                        {option.label}
                    </MyButton>
                ))}
            </div>
        </div>
    );
}
