import { MyPagination } from '@/components/design-system/pagination';
import { usePaginationState } from '@/hooks/pagination';
import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { StudentSearchBox } from '@/components/common/student-search-box';
import { ActivityLogDialog } from '@/components/common/student-slide-tracking/activity-log-dialog';
import { Dialog, DialogHeader, DialogContent, DialogTrigger } from '@/components/ui/dialog';
import { Avatar, AvatarFallback } from '@/components/ui/avatar';
import {
    ChartBar,
    Clock,
    CalendarBlank,
    Users,
    ArrowRight,
    DownloadSimple,
    Spinner,
} from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { useRouter } from '@tanstack/react-router';
import { useQuery } from '@tanstack/react-query';
import { getSlideActivityStats } from '@/services/study-library/slide-operations/slide-activity-stats';
import { downloadAllAssignmentSubmissions } from '@/services/study-library/slide-operations/download-assignment-submissions';
import { UserActivity } from '@/types/study-library/activity-stats-response-type';
import { useActivityStatsStore } from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-stores/activity-stats-store';
import { useContentStore } from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-stores/chapter-sidebar-store';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { AssignmentCheckSubmittedDialog } from './assignment-check-submitted-dialog';
import { useSlideDownloadAccess } from '@/hooks/useSlideDownloadAccess';
import { EmptyState } from '@/components/design-system/empty-state';
import { formatDate as formatDateLocale } from '@/lib/formatters';

export const ActivityStatsSidebar = ({
    open: controlledOpen,
    onOpenChange,
    hideTrigger = false,
}: {
    /** Controlled mode (e.g. opened from the ⋯ menu): pass open + onOpenChange and hideTrigger. */
    open?: boolean;
    onOpenChange?: (open: boolean) => void;
    hideTrigger?: boolean;
} = {}) => {
    const { t } = useTranslation('studyLibraryActivitySidebar');
    const [internalOpen, setInternalOpen] = useState(false);
    const isControlled = controlledOpen !== undefined;
    const open = isControlled ? controlledOpen : internalOpen;
    const setOpen = (o: boolean) => {
        if (isControlled) onOpenChange?.(o);
        else setInternalOpen(o);
    };
    const [isDownloading, setIsDownloading] = useState(false);
    const { canDownload, isResolved } = useSlideDownloadAccess();
    const canDownloadPdf = isResolved && canDownload('ASSIGNMENT_PDF');
    const [aiCheckOpen, setAiCheckOpen] = useState(false);
    const [searchInput, setSearchInput] = useState('');
    // What the API is actually filtered by. Kept separate from searchInput so typing is debounced.
    const [appliedSearch, setAppliedSearch] = useState('');

    const handleDownload = async () => {
        if (!slideId) return;
        setIsDownloading(true);
        try {
            await downloadAllAssignmentSubmissions(slideId, packageSessionId, canDownloadPdf);
        } catch (err) {
            console.error('Failed to download all submissions:', err);
        } finally {
            setIsDownloading(false);
        }
    };

    const handleSearchChange = (e: React.ChangeEvent<HTMLInputElement>) => {
        setSearchInput(e.target.value);
    };
    const router = useRouter();
    const {
        slideId: routeSlideId,
        courseId,
        levelId,
        sessionId,
    } = router.state.location.search as {
        slideId?: string;
        courseId?: string;
        levelId?: string;
        sessionId?: string;
    };
    const { activeItem } = useContentStore();
    const { getPackageSessionId } = useInstituteDetailsStore();
    const slideId = routeSlideId || activeItem?.id || '';
    // The slide is shared across batches; scope the activity list to the batch being viewed.
    const packageSessionId =
        getPackageSessionId({
            courseId: courseId ?? '',
            levelId: levelId ?? '',
            sessionId: sessionId ?? '',
        }) ?? undefined;

    const { page, pageSize, handlePageChange } = usePaginationState({
        initialPage: 0,
        initialPageSize: 10,
    });

    // A search always restarts from the first page — the old page number belongs to the unfiltered list.
    const applySearch = (value: string) => {
        setAppliedSearch(value.trim());
        handlePageChange(0);
    };

    useEffect(() => {
        const timer = setTimeout(() => applySearch(searchInput), 300);
        return () => clearTimeout(timer);
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [searchInput]);

    const {
        data: activityStats,
        isLoading,
        error,
    } = useQuery({
        ...getSlideActivityStats({
            slideId,
            page,
            size: pageSize,
            packageSessionId,
            search: appliedSearch,
        }),
        enabled: open && !!slideId,
    });

    const formatTimeSpent = (timeInSeconds: number) => {
        const hours = Math.floor(timeInSeconds / 3600);
        const minutes = Math.floor((timeInSeconds % 3600) / 60);
        const seconds = timeInSeconds % 60;
        if (hours > 0) return `${hours}h ${minutes}m`;
        if (minutes > 0) return `${minutes}m ${seconds}s`;
        return `${seconds}s`;
    };

    const formatLastActive = (iso: string) => {
        const d = new Date(iso);
        const now = new Date();
        const diffMs = now.getTime() - d.getTime();
        const diffMin = Math.floor(diffMs / 60000);
        const diffHr = Math.floor(diffMs / 3600000);
        const diffDays = Math.floor(diffMs / 86400000);
        if (diffMin < 1) return t('time.justNow');
        if (diffMin < 60) return t('time.minutesAgo', { count: diffMin });
        if (diffHr < 24) return t('time.hoursAgo', { count: diffHr });
        if (diffDays < 7) return t('time.daysAgo', { count: diffDays });
        return formatDateLocale(d, { day: 'numeric', month: 'short', year: 'numeric' });
    };

    const getInitials = (name: string) =>
        name
            .split(' ')
            .map((n) => n[0])
            .filter(Boolean)
            .slice(0, 2)
            .join('')
            .toUpperCase();

    const avatarColors = [
        'bg-neutral-100 text-neutral-700',
        'bg-neutral-100 text-neutral-700',
        'bg-neutral-100 text-neutral-700',
        'bg-neutral-100 text-neutral-700',
        'bg-neutral-100 text-neutral-700',
        'bg-neutral-100 text-neutral-700',
    ];
    const colorForName = (name: string) =>
        avatarColors[(name.charCodeAt(0) || 0) % avatarColors.length];

    type StudentRow = {
        id: string;
        user_id: string;
        full_name: string;
        time_spent_seconds: number;
        time_spent: string;
        last_active: string;
        last_active_raw: string;
        review_status: 'PENDING' | 'REVIEWED' | null;
        late_submission: boolean;
    };

    const students: StudentRow[] = useMemo(() => {
        if (!activityStats?.content) return [];
        return activityStats.content.map((item: UserActivity) => ({
            id: item.userId,
            user_id: item.userId,
            full_name: item.fullName,
            time_spent_seconds: item.totalTimeSpent,
            time_spent: formatTimeSpent(item.totalTimeSpent),
            last_active: formatLastActive(item.lastActive),
            last_active_raw: item.lastActive,
            review_status: item.reviewStatus ?? null,
            late_submission: !!item.lateSubmission,
        }));
    }, [activityStats]);

    // No client-side filtering: the API already returns only the matches, across every page.
    const totalParticipants = activityStats?.totalElements ?? 0;
    const avgTimeSeconds = students.length
        ? Math.round(
              students.reduce((acc: number, s: StudentRow) => acc + s.time_spent_seconds, 0) /
                  students.length
          )
        : 0;
    const totalPages = activityStats?.totalPages ?? 0;

    return (
        <Dialog open={open} onOpenChange={setOpen}>
            {!hideTrigger && (
                <DialogTrigger asChild>
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        layoutVariant="default"
                        title={t('activityStats')}
                    >
                        <ChartBar className="size-4 md:hidden" />
                        <span className="hidden md:inline">{t('activityStats')}</span>
                    </MyButton>
                </DialogTrigger>
            )}
            <DialogContent className="flex h-[680px] max-h-[92vh] w-[760px] max-w-[95vw] flex-col gap-0 overflow-hidden p-0 font-normal">
                {/* Hero header */}
                <DialogHeader className="flex shrink-0 flex-col gap-0 space-y-0">
                    <div className="flex items-center gap-3 border-b border-neutral-200 bg-card px-6 py-5">
                        <div className="flex flex-col">
                            <h2 className="text-title text-neutral-900">
                                {t('activityStats')}
                            </h2>
                            <p className="text-xs text-neutral-500">
                                {t('trackEngagementSubtitle')}
                            </p>
                        </div>
                        {activeItem?.source_type === 'ASSIGNMENT' && (
                            <MyButton
                                type="button"
                                scale="small"
                                buttonType="primary"
                                className="ml-auto gap-1.5 font-medium"
                                onClick={() => setAiCheckOpen(true)}
                                disabled={!slideId}
                                title="Check every submitted copy with AI - you review the marks before learners see them"
                            >
                                <AiMark size={14} />
                                Check submitted copies with AI
                            </MyButton>
                        )}
                        {activeItem?.source_type === 'ASSIGNMENT' && (
                            <button
                                type="button"
                                onClick={handleDownload}
                                disabled={isDownloading || !slideId}
                                className="ml-2 mr-6 flex items-center gap-1.5 rounded-md border border-primary-200 bg-primary-50 px-3 py-1.5 text-xs font-medium text-primary-600 transition-colors hover:bg-primary-100 disabled:cursor-not-allowed disabled:opacity-50"
                                title={t('downloadAllSubmissions')}
                            >
                                {isDownloading ? (
                                    <Spinner size={14} className="animate-spin" />
                                ) : (
                                    <DownloadSimple size={14} />
                                )}
                                {isDownloading ? t('downloading') : t('downloadCsv')}
                            </button>
                        )}
                    </div>

                    {/* Stat strip */}
                    <div className="grid grid-cols-2 gap-px border-b border-neutral-200 bg-neutral-100 sm:grid-cols-3">
                        <div className="flex items-center gap-3 bg-white px-6 py-3">
                            <Users className="size-5 shrink-0 text-neutral-500" />
                            <div>
                                <p className="text-caption font-medium text-neutral-500">
                                    {t('participants')}
                                </p>
                                <p className="text-sm font-semibold text-neutral-900">
                                    {totalParticipants}
                                </p>
                            </div>
                        </div>
                        <div className="flex items-center gap-3 bg-white px-6 py-3">
                            <Clock className="size-5 shrink-0 text-neutral-500" />
                            <div>
                                <p className="text-caption font-medium text-neutral-500">
                                    {t('avgTime')}
                                </p>
                                <p className="text-sm font-semibold text-neutral-900">
                                    {formatTimeSpent(avgTimeSeconds)}
                                </p>
                            </div>
                        </div>
                        <div className="hidden items-center gap-3 bg-white px-6 py-3 sm:flex">
                            <CalendarBlank className="size-5 shrink-0 text-neutral-500" />
                            <div>
                                <p className="text-caption font-medium text-neutral-500">
                                    {t('onThisPage')}
                                </p>
                                <p className="text-sm font-semibold text-neutral-900">
                                    {students.length}
                                </p>
                            </div>
                        </div>
                    </div>

                    {/* Search */}
                    <div className="border-b border-neutral-200 bg-white px-6 py-3">
                        <StudentSearchBox
                            searchInput={searchInput}
                            searchFilter={appliedSearch}
                            onSearchChange={handleSearchChange}
                            onSearchEnter={() => applySearch(searchInput)}
                            onClearSearch={() => {
                                setSearchInput('');
                                applySearch('');
                            }}
                            placeholder={t('searchPlaceholder')}
                        />
                    </div>
                </DialogHeader>

                {/* Body — student list */}
                <div className="flex min-h-0 flex-1 flex-col overflow-hidden bg-neutral-50">
                    <div className="flex-1 overflow-y-auto px-4 py-4">
                        {isLoading ? (
                            <div className="space-y-3">
                                {Array.from({ length: 6 }).map((_, idx) => (
                                    <div
                                        key={idx}
                                        className="h-16 animate-pulse rounded-lg border border-neutral-200 bg-white"
                                    />
                                ))}
                            </div>
                        ) : error ? (
                            <div className="flex h-32 items-center justify-center text-sm text-red-500">
                                {t('failedToLoad')}
                            </div>
                        ) : students.length === 0 ? (
                            <EmptyState
                                compact
                                title={searchInput ? t('noMatchesFound') : t('noActivityYet')}
                                description={searchInput
                                    ? t('tryDifferentSearch')
                                    : t('activityWillAppear')}
                                className="h-48"
                            />
                        ) : (
                            <div className="space-y-2">
                                {students.map((student: StudentRow) => (
                                    <button
                                        key={student.id}
                                        onClick={() =>
                                            useActivityStatsStore
                                                .getState()
                                                .openDialog(student.user_id, student.full_name)
                                        }
                                        className="group flex w-full items-center gap-3 rounded-lg border border-neutral-200 bg-white p-3 text-start transition-colors hover:border-primary-300"
                                    >
                                        <Avatar className="h-10 w-10">
                                            <AvatarFallback
                                                className={`text-sm font-semibold ${colorForName(
                                                    student.full_name
                                                )}`}
                                            >
                                                {getInitials(student.full_name)}
                                            </AvatarFallback>
                                        </Avatar>

                                        <div className="flex min-w-0 flex-1 flex-col">
                                            <p className="truncate text-sm font-semibold text-neutral-900">
                                                {student.full_name}
                                            </p>
                                            <div className="flex items-center gap-3 text-xs text-neutral-500">
                                                <span className="flex items-center gap-1">
                                                    <Clock size={12} />
                                                    {student.time_spent}
                                                </span>
                                                <span className="text-neutral-300">·</span>
                                                <span className="flex items-center gap-1">
                                                    <CalendarBlank size={12} />
                                                    {student.last_active}
                                                </span>
                                            </div>
                                        </div>

                                        {student.late_submission && (
                                            <span
                                                className="flex shrink-0 items-center rounded-full bg-warning-50 px-2 py-0.5 text-caption font-medium text-warning-700"
                                                title={t('lateSubmissionTooltip')}
                                            >
                                                {t('late')}
                                            </span>
                                        )}
                                        {student.review_status && (
                                            <span
                                                className={`flex shrink-0 items-center rounded-full px-2 py-0.5 text-caption font-medium ${
                                                    student.review_status === 'REVIEWED'
                                                        ? 'bg-success-50 text-success-700'
                                                        : 'bg-warning-50 text-warning-700'
                                                }`}
                                            >
                                                {student.review_status === 'REVIEWED'
                                                    ? t('checked')
                                                    : t('pendingReview')}
                                            </span>
                                        )}

                                        <div className="flex shrink-0 items-center gap-1.5 rounded-md border border-transparent px-2.5 py-1.5 text-xs font-medium text-primary-600 transition-colors group-hover:border-primary-200 group-hover:bg-primary-50">
                                            {t('viewActivity')}
                                            <ArrowRight size={12} />
                                        </div>
                                    </button>
                                ))}
                            </div>
                        )}
                    </div>

                    {totalPages > 1 && (
                        <div className="border-t border-neutral-200 bg-white px-4 py-3">
                            <MyPagination
                                currentPage={page}
                                totalPages={totalPages}
                                onPageChange={handlePageChange}
                            />
                        </div>
                    )}

                    <ActivityLogDialog />
                </div>
            </DialogContent>
            {activeItem?.source_type === 'ASSIGNMENT' && slideId && (
                <AssignmentCheckSubmittedDialog
                    open={aiCheckOpen}
                    onOpenChange={setAiCheckOpen}
                    slideId={slideId}
                    packageSessionId={packageSessionId}
                />
            )}
        </Dialog>
    );
};
