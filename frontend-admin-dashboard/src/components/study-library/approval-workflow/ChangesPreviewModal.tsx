import React, { useEffect, useMemo, useState } from 'react';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogFooter,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { MyButton } from '@/components/design-system/button';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { StatusPill } from '@/components/design-system/status-chips';
import { ErrorState } from '@/components/design-system/empty-state';
import { codeToWords } from '@/lib/formatters';
import { useStudyLibraryStore } from '@/stores/study-library/use-study-library-store';
import { useContentStore } from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-stores/chapter-sidebar-store';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { GET_SLIDES } from '@/constants/urls';
import { fetchModulesWithChapters } from '@/routes/study-library/courses/-services/getModulesWithChapters';
import { fetchCourseStudyLibraryDetails } from '@/routes/study-library/courses/-services/getStudyLibraryDetails';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';

interface ChangesPreviewModalProps {
    isOpen: boolean;
    onClose: () => void;
    courseId: string;
    onSubmitForApproval: () => void;
    isSubmitting: boolean;
    // false = the role publishes directly (no admin review); copy adapts.
    requireApproval?: boolean;
}

interface ChangesSummary {
    isNewCourse: boolean;
    originalCourseId: string | null;
    changesDetected: {
        newSlides: number;
        updatedSlides: number;
        totalSlides: number;
        newChapters: number;
        newModules: number;
        newSubjects: number;
    };
}

export function ChangesPreviewModal({
    isOpen,
    onClose,
    courseId,
    onSubmitForApproval,
    isSubmitting,
    requireApproval = true,
}: ChangesPreviewModalProps) {
    const { studyLibraryData } = useStudyLibraryStore();
    const { items: chapterSlides } = useContentStore();
    const { getPackageSessionId } = useInstituteDetailsStore();
    const courseTerm = getTerminology(ContentTerms.Course, SystemTerms.Course);
    const coursesTerm = getTerminologyPlural(ContentTerms.Course, SystemTerms.Course);
    const chapterTerm = getTerminology(ContentTerms.Chapters, SystemTerms.Chapters);
    const chaptersTerm = getTerminologyPlural(ContentTerms.Chapters, SystemTerms.Chapters);
    const [changesSummary, setChangesSummary] = useState<ChangesSummary | null>(null);
    const [loading, setLoading] = useState(false);
    const [error, setError] = useState<string | null>(null);
    const [courseWide, setCourseWide] = useState<null | {
        totals: { newSlides: number; updatedSlides: number; chaptersWithChanges: number };
        byChapter: Array<{
            chapterId: string;
            chapterName: string;
            newCount: number;
            updatedCount: number;
        }>;
    }>(null);

    // Derive per-chapter slide changes that the teacher just worked on
    const chapterSlideChanges = useMemo(() => {
        try {
            const slides = Array.isArray(chapterSlides) ? chapterSlides : [];
            // New is determined by parent_id per requirements
            const changed = slides.filter((s: any) => s.parent_id == null);

            const newSlides = changed;
            const updatedSlides: typeof changed = [];

            return {
                hasAny: changed.length > 0,
                newCount: newSlides.length,
                updatedCount: updatedSlides.length,
                changedSlides: changed.map((s) => ({
                    id: s.id,
                    title: s.title || 'Untitled slide',
                    type:
                        s.source_type === 'DOCUMENT'
                            ? s.document_slide?.type || 'DOCUMENT'
                            : s.source_type,
                    isNew: true,
                    status: s.status,
                })),
            };
        } catch {
            return { hasAny: false, newCount: 0, updatedCount: 0, changedSlides: [] as any[] };
        }
    }, [chapterSlides]);

    // Fetch changes data when modal opens
    useEffect(() => {
        if (isOpen && courseId) {
            fetchChangesData();
        }
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [isOpen, courseId]);

    const fetchChangesData = async () => {
        try {
            setLoading(true);
            setError(null);

            // Find current course data
            const currentCourse = studyLibraryData?.find((item) => item.course.id === courseId);

            if (!currentCourse) {
                throw new Error('Course not found');
            }

            const originalCourseId = currentCourse.course.originalCourseId || null;
            const isNewCourse = !originalCourseId;

            if (isNewCourse) {
                // For new courses, show all content as new
                const summary = await calculateNewCourseChanges(currentCourse);
                setChangesSummary({
                    isNewCourse: true,
                    originalCourseId: null,
                    changesDetected: summary,
                });
            } else {
                // For course updates, compare with original
                const summary = await compareWithOriginalCourse(courseId, originalCourseId);
                setChangesSummary({
                    isNewCourse: false,
                    originalCourseId,
                    changesDetected: summary,
                });
            }

            // Compute course-wide slide changes across all chapters (teacher view)
            const courseWideResult = await computeCourseWideSlideChanges(currentCourse);
            setCourseWide(courseWideResult);
        } catch (err) {
            console.error('Error fetching changes data:', err);
            setError('Failed to load changes data');
        } finally {
            setLoading(false);
        }
    };

    const computeCourseWideSlideChanges = async (courseData: any) => {
        try {
            const subjectSessionPairs = gatherSubjectSessionPairs(courseData);
            const chapters = await fetchChaptersForSubjects(subjectSessionPairs);
            const slidesData = await fetchSlidesForChapters(chapters);
            return processSlidesData(chapters, slidesData);
        } catch (e) {
            console.error('Error computing course-wide slide changes:', e);
            return null;
        }
    };

    const gatherSubjectSessionPairs = (courseData: any) => {
        const subjectSessionPairs: Array<{
            subjectId: string;
            packageSessionId: string;
            levelId: string;
            sessionId: string;
        }> = [];

        courseData.sessions?.forEach((session: any) => {
            const sessionId = session.session_dto?.id;
            session.level_with_details?.forEach((level: any) => {
                const levelId = level.id;
                level.subjects?.forEach((subject: any) => {
                    const subjectId = subject.id;
                    const packageSessionId = getPackageSessionId({
                        courseId: courseData.course.id,
                        levelId,
                        sessionId,
                    });
                    if (subjectId && packageSessionId) {
                        subjectSessionPairs.push({
                            subjectId,
                            packageSessionId,
                            levelId,
                            sessionId,
                        });
                    }
                });
            });
        });

        return subjectSessionPairs;
    };

    const fetchChaptersForSubjects = async (subjectSessionPairs: any[]) => {
        const modulesBatches = await Promise.all(
            subjectSessionPairs.map((p) =>
                fetchModulesWithChapters(p.subjectId, p.packageSessionId)
            )
        );

        const chapters: Array<{ id: string; name: string }> = [];
        modulesBatches.forEach((modules: unknown[]) => {
            (
                modules as Array<{
                    chapters?: Array<{ chapter?: { id: string; chapter_name?: string } }>;
                }>
            )?.forEach((m) => {
                m.chapters?.forEach((c) => {
                    if (c?.chapter?.id) {
                        chapters.push({
                            id: c.chapter.id,
                            name: c.chapter.chapter_name || `Untitled ${chapterTerm}`,
                        });
                    }
                });
            });
        });

        // Dedupe chapters by id
        const uniqueChaptersMap = new Map<string, string>();
        chapters.forEach((c) => uniqueChaptersMap.set(c.id, c.name));

        return uniqueChaptersMap;
    };

    const fetchSlidesForChapters = async (chaptersMap: Map<string, string>) => {
        const chapterIds = Array.from(chaptersMap.keys());
        return await Promise.all(
            chapterIds.map((cid) =>
                authenticatedAxiosInstance
                    .get(`${GET_SLIDES}?chapterId=${cid}`)
                    .then((r) => ({ id: cid, slides: r.data }))
            )
        );
    };

    const processSlidesData = (chaptersMap: Map<string, string>, slidesBatches: any[]) => {
        const byChapter: Array<{
            chapterId: string;
            chapterName: string;
            newCount: number;
            updatedCount: number;
        }> = [];
        let totalNew = 0;
        let totalUpdated = 0;

        slidesBatches.forEach(({ id, slides }) => {
            let newCount = 0;
            const updatedCount = 0;
            (slides || []).forEach((s: any) => {
                // parent_id null means newly added slide at any level
                const isNew = s?.parent_id == null;
                if (isNew) newCount += 1;
            });
            if (newCount + updatedCount > 0) {
                byChapter.push({
                    chapterId: id,
                    chapterName: chaptersMap.get(id) || `Untitled ${chapterTerm}`,
                    newCount,
                    updatedCount,
                });
                totalNew += newCount;
                totalUpdated += updatedCount;
            }
        });

        return {
            totals: {
                newSlides: totalNew,
                updatedSlides: totalUpdated,
                chaptersWithChanges: byChapter.length,
            },
            byChapter,
        };
    };

    const calculateNewCourseChanges = async (courseData: any) => {
        // Count all content as new for new courses
        const totalSlides = 0;
        const totalChapters = 0;
        const totalModules = 0;
        let totalSubjects = 0;

        courseData.sessions?.forEach((session: any) => {
            session.level_with_details?.forEach((level: any) => {
                totalSubjects += level.subjects?.length || 0;
                // Note: We'd need to access modules and chapters data from the modules store
                // For now, we'll provide a basic count
            });
        });

        return {
            newSlides: totalSlides, // This would need access to slides data
            updatedSlides: 0,
            totalSlides: totalSlides,
            newChapters: totalChapters,
            newModules: totalModules,
            newSubjects: totalSubjects,
        };
    };

    const compareWithOriginalCourse = async (currentCourseId: string, originalCourseId: string) => {
        try {
            // Fetch original course data using course-specific API
            const originalData = await fetchCourseStudyLibraryDetails(originalCourseId);
            // The course-init API returns an array with a single course
            const originalCourse = Array.isArray(originalData)
                ? originalData.find((item: any) => item.course.id === originalCourseId)
                : originalData;

            if (!originalCourse) {
                throw new Error('Original course not found');
            }

            // For now, return basic comparison
            // In a real implementation, you'd compare the course structures
            return {
                newSlides: 0, // This would require detailed comparison
                updatedSlides: 0,
                totalSlides: 0,
                newChapters: 0,
                newModules: 0,
                newSubjects: 0,
            };
        } catch (error) {
            console.error('Error comparing with original course:', error);
            throw error;
        }
    };

    const handleSubmit = () => {
        onSubmitForApproval();
        onClose();
    };

    if (!isOpen) return null;

    const found = changesSummary?.changesDetected;
    const changeLines = found
        ? [
              [found.newSlides, 'new slides'] as const,
              [found.updatedSlides, 'updated slides'] as const,
              [found.newSubjects, 'new subjects'] as const,
              [found.newModules, 'new modules'] as const,
              [found.newChapters, `new ${chaptersTerm.toLocaleLowerCase()}`] as const,
          ]
              .filter(([count]) => count > 0)
              .map(([count, what]) => `${count} ${what}`)
        : [];

    return (
        <Dialog open={isOpen} onOpenChange={onClose}>
            <DialogContent className="max-w-2xl">
                <DialogHeader>
                    <DialogTitle>
                        {requireApproval ? 'Check before you send it' : 'Check before you publish'}
                    </DialogTitle>
                    <DialogDescription>
                        What changed in this {courseTerm.toLocaleLowerCase()} since it was last
                        published.
                    </DialogDescription>
                </DialogHeader>

                <div className="max-h-96 overflow-y-auto">
                    {loading ? (
                        <div className="flex items-center justify-center gap-3 py-8">
                            <DashboardLoader size={24} />
                            <span className="text-body text-neutral-600">Looking for changes…</span>
                        </div>
                    ) : error ? (
                        <ErrorState title={error} onRetry={fetchChangesData} />
                    ) : changesSummary ? (
                        <div className="flex flex-col gap-5">
                            <section className="flex flex-col gap-2">
                                <h3 className="text-title text-neutral-900">
                                    {changesSummary.isNewCourse
                                        ? `New ${courseTerm.toLocaleLowerCase()}, all of it is new`
                                        : `Changes to a published ${courseTerm.toLocaleLowerCase()}`}
                                </h3>
                                {changesSummary.isNewCourse ? (
                                    <StatStrip columns={4}>
                                        <Stat
                                            label="Subjects"
                                            value={changesSummary.changesDetected.newSubjects}
                                        />
                                        <Stat
                                            label="Modules"
                                            value={changesSummary.changesDetected.newModules}
                                        />
                                        <Stat
                                            label={chaptersTerm}
                                            value={changesSummary.changesDetected.newChapters}
                                        />
                                        <Stat
                                            label="Slides"
                                            value={changesSummary.changesDetected.totalSlides}
                                        />
                                    </StatStrip>
                                ) : (
                                    changeLines.length > 0 && (
                                        <ul className="flex flex-col gap-1 text-body text-neutral-800">
                                            {changeLines.map((line) => (
                                                <li key={line}>{line}</li>
                                            ))}
                                        </ul>
                                    )
                                )}
                                {!changesSummary.isNewCourse && (
                                    <p className="text-caption text-neutral-600">
                                        Based on the original {courseTerm.toLocaleLowerCase()}{' '}
                                        {changesSummary.originalCourseId}
                                    </p>
                                )}
                            </section>

                            {chapterSlideChanges.hasAny && (
                                <section className="flex flex-col gap-2">
                                    <div>
                                        <h3 className="text-title text-neutral-900">
                                            Slides you changed in this{' '}
                                            {chapterTerm.toLocaleLowerCase()}
                                        </h3>
                                        <p className="text-body text-neutral-600">
                                            {chapterSlideChanges.newCount} new,{' '}
                                            {chapterSlideChanges.updatedCount} updated.{' '}
                                            {requireApproval
                                                ? 'This is what the admin will review.'
                                                : 'This is what goes live.'}
                                        </p>
                                    </div>
                                    <ul className="max-h-40 divide-y divide-neutral-100 overflow-y-auto rounded-xl border border-neutral-200 bg-card">
                                        {chapterSlideChanges.changedSlides.map((s) => (
                                            <li
                                                key={s.id}
                                                className="flex items-center justify-between gap-3 px-4 py-2.5"
                                            >
                                                <div className="min-w-0">
                                                    <p className="truncate text-body text-neutral-900">
                                                        {s.title}
                                                    </p>
                                                    <p className="truncate text-caption text-neutral-600">
                                                        {codeToWords(s.type)}
                                                    </p>
                                                </div>
                                                <StatusPill tone={s.isNew ? 'success' : 'info'}>
                                                    {s.isNew
                                                        ? 'New'
                                                        : s.status === 'UNSYNC'
                                                          ? 'Updated'
                                                          : 'Changed'}
                                                </StatusPill>
                                            </li>
                                        ))}
                                    </ul>
                                </section>
                            )}

                            {courseWide && (
                                <section className="flex flex-col gap-2">
                                    <div>
                                        <h3 className="text-title text-neutral-900">
                                            In all {chaptersTerm.toLocaleLowerCase()} of the{' '}
                                            {courseTerm.toLocaleLowerCase()}
                                        </h3>
                                        <p className="text-body text-neutral-600">
                                            {courseWide.totals.newSlides} new,{' '}
                                            {courseWide.totals.updatedSlides} updated,{' '}
                                            {chaptersTerm.toLocaleLowerCase()} with changes:{' '}
                                            {courseWide.totals.chaptersWithChanges}
                                        </p>
                                    </div>
                                    {courseWide.byChapter.length > 0 ? (
                                        <div className="max-h-48 overflow-y-auto rounded-xl border border-neutral-200">
                                            <Table bare compact>
                                                <TableHeader className="sticky top-0 bg-neutral-50 shadow-baseline">
                                                    <TableRow>
                                                        <TableHead>{chapterTerm}</TableHead>
                                                        <TableHead className="text-end">New</TableHead>
                                                        <TableHead className="text-end">
                                                            Updated
                                                        </TableHead>
                                                    </TableRow>
                                                </TableHeader>
                                                <TableBody>
                                                    {courseWide.byChapter.map((c) => (
                                                        <TableRow key={c.chapterId}>
                                                            <TableCell className="max-w-72 truncate">
                                                                {c.chapterName}
                                                            </TableCell>
                                                            <TableCell className="text-end">
                                                                {c.newCount}
                                                            </TableCell>
                                                            <TableCell className="text-end">
                                                                {c.updatedCount}
                                                            </TableCell>
                                                        </TableRow>
                                                    ))}
                                                </TableBody>
                                            </Table>
                                        </div>
                                    ) : (
                                        <p className="text-body text-neutral-600">
                                            Nothing changed in the other{' '}
                                            {chaptersTerm.toLocaleLowerCase()}.
                                        </p>
                                    )}
                                </section>
                            )}

                            <section className="rounded-lg border border-neutral-200 bg-neutral-50 p-4">
                                <h3 className="text-body font-semibold text-neutral-900">
                                    What happens next
                                </h3>
                                <ul className="mt-1.5 flex list-disc flex-col gap-1 ps-5 text-body text-neutral-700">
                                    {(requireApproval
                                        ? [
                                              `An admin reviews your ${courseTerm.toLocaleLowerCase()}`,
                                              'You get a message when the review is done',
                                              `You can follow it under "${coursesTerm} In Review"`,
                                              'You can take it back and change it',
                                          ]
                                        : [
                                              `Your ${courseTerm.toLocaleLowerCase()} is published at once`,
                                              'Learners can be enrolled as soon as it is live',
                                              `It shows as Published under "Authored ${coursesTerm}"`,
                                          ]
                                    ).map((line) => (
                                        <li key={line}>{line}</li>
                                    ))}
                                </ul>
                            </section>
                        </div>
                    ) : null}
                </div>

                <DialogFooter>
                    <MyButton buttonType="secondary" onClick={onClose} disabled={isSubmitting}>
                        Cancel
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        onClick={handleSubmit}
                        disabled={isSubmitting || loading || !!error}
                    >
                        {isSubmitting
                            ? requireApproval
                                ? 'Sending…'
                                : 'Publishing…'
                            : requireApproval
                              ? 'Send for approval'
                              : 'Publish'}
                    </MyButton>
                </DialogFooter>
            </DialogContent>
        </Dialog>
    );
}
