import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import {
    ArrowSquareOut,
    FilePdf,
    FileText,
    Package,
    PlayCircle,
    Prohibit,
    SpeakerHigh,
    Warning,
} from '@phosphor-icons/react';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Checkbox } from '@/components/ui/checkbox';
import { Input } from '@/components/ui/input';
import { getLearnerPortalUrl } from '@/lib/learner-portal-url';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { getServerErrorMessage } from '../-utils/server-error-message';
import {
    fetchCatalogueTag,
    freePreviewQuery,
    saveFreePreview,
    type FreePreviewChoice,
} from '../-services/free-preview';
import {
    changesOf,
    defaultLimit,
    groupByChapter,
    marksToDraft,
    type FreePreviewDraft,
} from '../-utils/free-preview-draft';

const KIND_ICON = {
    VIDEO: PlayCircle,
    AUDIO: SpeakerHigh,
    SCORM: Package,
    PDF: FilePdf,
    DOC: FileText,
    HTML: FileText,
} as const;

interface FreePreviewDialogProps {
    open: boolean;
    onClose: () => void;
    courseId: string;
    packageSessionId: string;
    /** Opened from a chapter's menu: its lessons come ticked. */
    chapterId?: string | null;
}

/**
 * Choose the lessons visitors can open before they enrol. A long lecture or
 * PDF can be opened in part: the first minutes, or the first pages.
 */
export const FreePreviewDialog = ({
    open,
    onClose,
    courseId,
    packageSessionId,
    chapterId,
}: FreePreviewDialogProps) => {
    const { t } = useTranslation('studyLibraryFreePreview');
    const queryClient = useQueryClient();
    const instituteDetails = useInstituteDetailsStore((s) => s.instituteDetails);
    const query = freePreviewQuery(courseId, packageSessionId);
    const { data, isLoading, isError, refetch } = useQuery({ ...query, enabled: open && !!courseId });
    const { data: tag } = useQuery({
        queryKey: ['free-preview-site-tag'],
        queryFn: fetchCatalogueTag,
        enabled: open,
        staleTime: 5 * 60_000,
    });

    const [draft, setDraft] = useState<FreePreviewDraft>({});
    // Start from what is saved each time the dialog opens; a chapter's menu also ticks its lessons.
    useEffect(() => {
        if (!open || !data) return;
        const start = marksToDraft(data.lessons);
        data.choices.forEach((c) => {
            if (chapterId && c.chapter_id === chapterId && c.kind && !(c.slide_id in start)) {
                start[c.slide_id] = defaultLimit(c);
            }
        });
        setDraft(start);
    }, [open, data, chapterId]);

    const chapters = useMemo(() => groupByChapter(data?.choices ?? []), [data?.choices]);
    const freeCount = (data?.choices ?? []).filter((c) => c.slide_id in draft).length;
    const changes = changesOf(data?.lessons ?? [], draft);
    const hasVideoLimit = (data?.choices ?? []).some(
        (c) => c.kind === 'VIDEO' && typeof draft[c.slide_id] === 'number'
    );

    const save = useMutation({
        mutationFn: () => saveFreePreview(courseId, packageSessionId, changes),
        onSuccess: (view) => {
            queryClient.setQueryData(query.queryKey, view);
            toast.success(t('saved'));
            onClose();
        },
        onError: (error) => toast.error(getServerErrorMessage(error, t('saveFailed'))),
    });

    const toggle = (choice: FreePreviewChoice, on: boolean) =>
        setDraft((d) => {
            const next = { ...d };
            if (on) next[choice.slide_id] = defaultLimit(choice);
            else delete next[choice.slide_id];
            return next;
        });
    const toggleChapter = (lessons: FreePreviewChoice[], on: boolean) =>
        setDraft((d) => {
            const next = { ...d };
            lessons.forEach((l) => {
                if (!l.kind) return;
                if (!on) delete next[l.slide_id];
                else if (!(l.slide_id in next)) next[l.slide_id] = defaultLimit(l);
            });
            return next;
        });
    const setLimit = (slideId: string, text: string) => {
        const n = parseInt(text.replace(/\D/g, '').slice(0, 3), 10);
        setDraft((d) => ({ ...d, [slideId]: Number.isFinite(n) && n > 0 ? Math.min(n, 600) : null }));
    };

    const visitorUrl = tag
        ? getLearnerPortalUrl(`/${tag}/${courseId}`, instituteDetails?.learner_portal_base_url)
        : null;
    const funnel = data?.funnel;

    return (
        <MyDialog
            open={open}
            onOpenChange={(next) => !next && onClose()}
            heading={t('heading')}
            dialogWidth="max-w-3xl"
            footerLeft={
                <span className="text-sm text-neutral-600">
                    {t('count', { free: freeCount, total: data?.choices.length ?? 0 })}
                </span>
            }
            footer={
                <>
                    <MyButton buttonType="secondary" onClick={onClose}>
                        {t('cancel')}
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        onClick={() => save.mutate()}
                        disable={save.isPending || (!changes.set.length && !changes.remove.length)}
                    >
                        {save.isPending ? t('saving') : t('save')}
                    </MyButton>
                </>
            }
        >
            <div className="space-y-4">
                <div className="flex flex-wrap items-start justify-between gap-3">
                    <p className="max-w-xl text-sm text-neutral-600">{t('intro')}</p>
                    {visitorUrl && data?.course_public && (
                        <a
                            href={visitorUrl}
                            target="_blank"
                            rel="noopener noreferrer"
                            className="inline-flex items-center gap-1 text-sm font-medium text-primary-500 hover:underline"
                        >
                            {t('viewAsVisitor')}
                            <ArrowSquareOut size={14} />
                        </a>
                    )}
                </div>

                {data && !data.course_public && (
                    <Alert>
                        <Warning size={16} />
                        <AlertDescription>{t('notPublic')}</AlertDescription>
                    </Alert>
                )}

                {funnel && data.lessons.length > 0 && (
                    <dl className="grid grid-cols-2 gap-px overflow-hidden rounded-lg border border-neutral-200 bg-neutral-200 sm:grid-cols-4">
                        {(
                            [
                                ['pageVisitors', funnel.page_visitors],
                                ['previewVisitors', funnel.preview_visitors],
                                ['leads', funnel.leads],
                                ['enrolled', funnel.enrolled],
                            ] as const
                        ).map(([key, value]) => (
                            <div key={key} className="bg-white px-4 py-3">
                                <dt className="text-caption text-neutral-500">{t(`funnel.${key}`)}</dt>
                                <dd className="text-lg font-semibold text-neutral-700">{value}</dd>
                            </div>
                        ))}
                    </dl>
                )}
                {funnel && data.lessons.length > 0 && (
                    <p className="text-caption text-neutral-500">{t('funnel.note')}</p>
                )}

                {isLoading && (
                    <div className="space-y-2" aria-hidden>
                        {[0, 1, 2].map((k) => (
                            <div key={k} className="h-12 animate-pulse rounded-lg bg-neutral-100" />
                        ))}
                    </div>
                )}
                {isError && (
                    <div className="rounded-lg border border-neutral-200 p-6 text-center text-sm text-neutral-600">
                        <p>{t('loadFailed')}</p>
                        <MyButton buttonType="text" onClick={() => void refetch()}>
                            {t('retry')}
                        </MyButton>
                    </div>
                )}
                {data && chapters.length === 0 && (
                    <p className="rounded-lg border border-dashed border-neutral-300 p-6 text-center text-sm text-neutral-500">
                        {t('empty')}
                    </p>
                )}

                {chapters.map((chapter) => {
                    const usable = chapter.lessons.filter((l) => l.kind);
                    const ticked = usable.filter((l) => l.slide_id in draft).length;
                    return (
                        <section key={chapter.id} className="overflow-hidden rounded-lg border border-neutral-200">
                            <label className="flex cursor-pointer items-center gap-3 border-b border-neutral-200 bg-neutral-50 px-4 py-2.5">
                                <Checkbox
                                    checked={
                                        ticked === 0 ? false : ticked === usable.length ? true : 'indeterminate'
                                    }
                                    disabled={usable.length === 0}
                                    onCheckedChange={(on) => toggleChapter(chapter.lessons, on === true)}
                                />
                                <span className="min-w-0 flex-1 truncate text-sm font-semibold text-neutral-700">
                                    {chapter.name || t('allLessons')}
                                </span>
                                <span className="text-caption text-neutral-500">
                                    {t('chapterCount', { free: ticked, total: chapter.lessons.length })}
                                </span>
                            </label>
                            <ul className="divide-y divide-neutral-100">
                                {chapter.lessons.map((lesson) => {
                                    const Icon = lesson.kind ? KIND_ICON[lesson.kind] : Prohibit;
                                    const on = lesson.slide_id in draft;
                                    const limit = draft[lesson.slide_id];
                                    const inputId = `free-limit-${lesson.slide_id}`;
                                    return (
                                        <li key={lesson.slide_id} className="flex flex-wrap items-center gap-3 px-4 py-2.5">
                                            <label className="flex min-w-0 flex-1 cursor-pointer items-center gap-3">
                                                <Checkbox
                                                    checked={on}
                                                    disabled={!lesson.kind}
                                                    onCheckedChange={(next) => toggle(lesson, next === true)}
                                                />
                                                <Icon size={18} className="shrink-0 text-neutral-500" />
                                                <span className="min-w-0">
                                                    <span className="block truncate text-sm text-neutral-700" title={lesson.title}>
                                                        {lesson.title}
                                                    </span>
                                                    <span className="text-caption text-neutral-500">
                                                        {!lesson.kind
                                                            ? t('notSupported')
                                                            : (lesson.kind === 'VIDEO' || lesson.kind === 'AUDIO') &&
                                                                lesson.duration_millis
                                                              ? t('minutesLong', {
                                                                    count: Math.max(1, Math.round(lesson.duration_millis / 60_000)),
                                                                })
                                                              : lesson.kind === 'PDF' && lesson.total_pages
                                                                ? t('pagesLong', { count: lesson.total_pages })
                                                                : lesson.kind === 'AUDIO'
                                                                  ? t('audio')
                                                                  : lesson.kind === 'SCORM'
                                                                    ? t('scorm')
                                                                    : t('document')}
                                                    </span>
                                                </span>
                                            </label>
                                            {on && (lesson.kind === 'VIDEO' || lesson.kind === 'PDF') && (
                                                <div className="flex items-center gap-2 text-sm text-neutral-600">
                                                    <label htmlFor={inputId}>{t('first')}</label>
                                                    <Input
                                                        id={inputId}
                                                        inputMode="numeric"
                                                        value={limit ?? ''}
                                                        placeholder={t('all')}
                                                        onChange={(e) => setLimit(lesson.slide_id, e.target.value)}
                                                        className="h-8 w-16 text-center"
                                                    />
                                                    <span>{lesson.kind === 'VIDEO' ? t('minutes') : t('pages')}</span>
                                                </div>
                                            )}
                                        </li>
                                    );
                                })}
                            </ul>
                        </section>
                    );
                })}

                {chapters.length > 0 && (
                    <p className="text-caption text-neutral-500">
                        {t('limitHint')} {hasVideoLimit && t('videoLimitHint')}
                    </p>
                )}
            </div>
        </MyDialog>
    );
};
