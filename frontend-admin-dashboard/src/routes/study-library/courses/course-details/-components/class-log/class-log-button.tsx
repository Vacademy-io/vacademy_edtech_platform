import { useMemo, useState } from 'react';
import { useQueries } from '@tanstack/react-query';
import { Notebook, Spinner } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { StatusChip } from '@/components/design-system/status-chips';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { formatDateTime } from '@/lib/formatters';
import { fetchPdfSlideIds, useClassLog } from '@/services/class-notes';
import type { ClassLogEntry, ClassSitting } from '@/services/class-notes';
import { useGetUserBasicDetails } from '@/services/get_user_basic_details';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { teachBatchLabel } from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-components/teach/teach-batches';
import type { TeachBatch } from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-components/teach/teach-batches';
import { EmptyState } from '@/components/design-system/empty-state';

/**
 * "Class log" for one batch: every lecture taught in Teach mode, how far the
 * class got, and each sitting (date, teacher, slides). Nothing is fetched
 * until the dialog is opened.
 */
export function ClassLogButton({ packageSessionId }: { packageSessionId: string }) {
    const { t } = useTranslation('classNotes');
    const [open, setOpen] = useState(false);
    const batch = useInstituteDetailsStore((s) =>
        s.instituteDetails?.batches_for_sessions.find((b) => b.id === packageSessionId)
    );
    const batchName = batch ? teachBatchLabel(batch as TeachBatch) : '';

    return (
        <>
            <MyButton
                type="button"
                buttonType="secondary"
                scale="small"
                onClick={() => setOpen(true)}
            >
                <Notebook size={16} />
                {t('log.button')}
            </MyButton>
            <MyDialog
                heading={t('log.heading')}
                open={open}
                onOpenChange={setOpen}
                dialogWidth="max-w-2xl"
            >
                {open && <ClassLogList packageSessionId={packageSessionId} batchName={batchName} />}
            </MyDialog>
        </>
    );
}

function ClassLogList({
    packageSessionId,
    batchName,
}: {
    packageSessionId: string;
    batchName: string;
}) {
    const { t } = useTranslation('classNotes');
    const instituteId = getCurrentInstituteId() || '';
    const log = useClassLog(instituteId, packageSessionId, true);

    // Sittings carry only the teacher's user id; look the names up once.
    const teacherIds = useMemo(() => {
        const ids: string[] = [];
        (log.data || []).forEach((entry) =>
            (entry.sittings || []).forEach((sitting) => {
                const id = sitting.teacher_user_id;
                if (id && ids.indexOf(id) === -1) ids.push(id);
            })
        );
        return ids.sort();
    }, [log.data]);
    const teachers = useGetUserBasicDetails(teacherIds);
    const teacherNames = useMemo(() => {
        const names: Record<string, string> = {};
        (teachers.data || []).forEach((user) => {
            if (user?.id && user.name) names[user.id] = user.name;
        });
        return names;
    }, [teachers.data]);

    // A PDF lecture is taught page by page: find which lectures are PDFs so
    // their rows say "pages". Until that is known a row keeps the "slides" wording.
    const chapterIds = useMemo(() => {
        const ids: string[] = [];
        (log.data || []).forEach((entry) => {
            if (entry.chapter_id && ids.indexOf(entry.chapter_id) === -1)
                ids.push(entry.chapter_id);
        });
        return ids.sort();
    }, [log.data]);
    const pdfLists = useQueries({
        queries: chapterIds.map((chapterId) => ({
            queryKey: ['CLASS_NOTES_LOG_PDF_SLIDES', chapterId],
            queryFn: () => fetchPdfSlideIds(chapterId),
            staleTime: 60 * 60 * 1000,
            retry: false,
        })),
    });
    const pdfSlideIds: Record<string, true> = {};
    pdfLists.forEach((list) => (list.data || []).forEach((id) => (pdfSlideIds[id] = true)));

    if (log.isLoading) {
        return (
            <div className="flex items-center justify-center gap-2 py-10 text-body text-neutral-500">
                <Spinner size={20} className="animate-spin" />
                {t('log.loading')}
            </div>
        );
    }

    if (log.isError) {
        return (
            <EmptyState
                compact
                tone="danger"
                title={t('log.error')}
                action={
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        onClick={() => void log.refetch()}
                    >
                        {t('player.retry')}
                    </MyButton>
                }
            />
        );
    }

    const entries = log.data || [];

    return (
        <div className="flex flex-col gap-4">
            {batchName && (
                <p className="text-caption text-neutral-500">
                    {t('player.batch', { batch: batchName })}
                </p>
            )}
            {entries.length === 0 ? (
                <p className="py-8 text-center text-body text-neutral-500">{t('log.empty')}</p>
            ) : (
                entries.map((entry) => (
                    <ClassLogCard
                        key={entry.id}
                        entry={entry}
                        teacherNames={teacherNames}
                        page={pdfSlideIds[entry.slide_id] === true}
                    />
                ))
            )}
        </div>
    );
}

function ClassLogCard({
    entry,
    teacherNames,
    page,
}: {
    entry: ClassLogEntry;
    teacherNames: Record<string, string>;
    /** The lecture is a PDF: count pages, not slides. */
    page: boolean;
}) {
    const { t } = useTranslation('classNotes');
    // max_slide_reached is a 0-based slide index, so "covered" is one more.
    const total = entry.total_slides ?? 0;
    const covered =
        total > 0 ? Math.min(total, entry.max_slide_reached + 1) : entry.max_slide_reached + 1;
    const sittings = entry.sittings || [];

    return (
        <div className="flex flex-col gap-3 rounded-lg border border-neutral-200 p-4">
            <div className="flex flex-wrap items-start justify-between gap-2">
                <div className="flex min-w-0 flex-1 flex-col gap-1">
                    <p className="break-words text-subtitle font-semibold text-neutral-700">
                        {entry.slide_title || t('log.untitled')}
                    </p>
                    <p className="text-caption text-neutral-500">
                        {total > 0
                            ? t(page ? 'log.coveredPages' : 'log.covered', { covered, total })
                            : t(page ? 'log.coveredPagesNoTotal' : 'log.coveredNoTotal', {
                                  covered,
                              })}
                        {entry.last_taught_at &&
                            ` · ${t('log.lastTaught', { date: formatDateTime(entry.last_taught_at) })}`}
                    </p>
                </div>
                <StatusChip
                    text={entry.shared_with_learners ? t('log.shared') : t('log.notShared')}
                    textSize="text-caption"
                    status={entry.shared_with_learners ? 'SUCCESS' : 'INFO'}
                    showIcon={false}
                />
            </div>

            {sittings.length > 0 && (
                <ul className="flex flex-col divide-y divide-neutral-100 rounded-md bg-neutral-50 px-3">
                    {sittings.map((sitting, i) => (
                        <SittingRow
                            key={sitting.id || `${sitting.started_at}-${i}`}
                            sitting={sitting}
                            page={page}
                            teacherName={
                                (sitting.teacher_user_id &&
                                    teacherNames[sitting.teacher_user_id]) ||
                                ''
                            }
                        />
                    ))}
                </ul>
            )}
        </div>
    );
}

function SittingRow({
    sitting,
    teacherName,
    page,
}: {
    sitting: ClassSitting;
    teacherName: string;
    page: boolean;
}) {
    const { t } = useTranslation('classNotes');
    const from = Math.min(sitting.from_slide, sitting.to_slide) + 1;
    const to = Math.max(sitting.from_slide, sitting.to_slide) + 1;
    return (
        <li className="flex flex-wrap items-center justify-between gap-x-4 gap-y-1 py-2 text-caption text-neutral-600">
            <span className="font-semibold text-neutral-700">
                {sitting.started_at ? formatDateTime(sitting.started_at) : '—'}
            </span>
            <span className="min-w-0 flex-1 truncate">
                {teacherName || t('log.unknownTeacher')}
            </span>
            <span className="tabular-nums">
                {from === to
                    ? t(page ? 'log.sittingPage' : 'log.sittingSlide', { number: to })
                    : t(page ? 'log.sittingPages' : 'log.sittingSlides', { from, to })}
            </span>
        </li>
    );
}
