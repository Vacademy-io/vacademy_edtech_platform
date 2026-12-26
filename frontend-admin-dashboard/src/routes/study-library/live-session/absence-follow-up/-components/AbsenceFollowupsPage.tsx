/**
 * Absence follow-ups: learners who missed live classes in a row without telling the institute.
 * Staff call them, log what they said and mark the follow-up done.
 */
import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useQuery } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { toast } from 'sonner';
import type { ColumnDef } from '@tanstack/react-table';
import {
    ArrowClockwise,
    ArrowRight,
    BellSimpleSlash,
    DownloadSimple,
    MagnifyingGlass,
    Phone,
    PhoneCall,
    WarningCircle,
} from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyTable } from '@/components/design-system/table';
import { MyPagination } from '@/components/design-system/pagination';
import { Input } from '@/components/ui/input';
import { Skeleton } from '@/components/ui/skeleton';
import { AbsenceStageBadge } from '@/components/shared/absence-stage-badge';
import { cn } from '@/lib/utils';
import { formatDateTime, formatRelative } from '@/lib/formatters';
import { isUserAdmin } from '@/utils/userDetails';
import { serverErrorMessage } from '@/services/payment-logs';
import {
    absenceKeys,
    fetchAbsenceFollowups,
    type AbsenceFollowup,
} from '@/services/absence-followup';
import {
    FOLLOWUP_TABS,
    countByStatus,
    followupsCsv,
    formatDay,
    matchesFollowupSearch,
    missedDatesText,
    sortFollowups,
    stageChips,
    type FollowupTab,
} from '../-utils/absence-followups';
import { LogCallDialog } from './LogCallDialog';

const PAGE_SIZE = 50;

export function AbsenceFollowupsPage() {
    const { t } = useTranslation('absenceFollowups');
    const navigate = useNavigate();
    const [tab, setTab] = useState<FollowupTab>('OPEN');
    const [search, setSearch] = useState('');
    const [stage, setStage] = useState<string | null>(null);
    const [page, setPage] = useState(0);
    const [logging, setLogging] = useState<AbsenceFollowup | null>(null);

    const list = useQuery({
        queryKey: absenceKeys.list('all'),
        queryFn: () => fetchAbsenceFollowups('all'),
        staleTime: 30_000,
    });

    useEffect(() => setPage(0), [tab, search, stage]);

    const all = useMemo(() => list.data?.items ?? [], [list.data]);
    const tabRows = useMemo(() => all.filter((r) => r.status === tab), [all, tab]);
    const chips = useMemo(() => stageChips(tabRows), [tabRows]);
    useEffect(() => {
        if (stage && !chips.includes(stage)) setStage(null);
    }, [chips, stage]);
    const rows = useMemo(
        () =>
            sortFollowups(
                tabRows.filter(
                    (r) => (!stage || r.stage === stage) && matchesFollowupSearch(r, search)
                )
            ),
        [tabRows, stage, search]
    );
    const counts = countByStatus(all);

    const columns = useMemo<ColumnDef<AbsenceFollowup>[]>(() => {
        const dash = <span className="text-neutral-400">—</span>;
        return [
            {
                id: 'student',
                header: t('col.student'),
                size: 220,
                cell: ({ row: { original: r } }) => (
                    <div className="min-w-0 space-y-0.5">
                        <div className="flex items-center gap-2">
                            <AbsenceStageBadge stage={r.stage} missedCount={r.missed_count} />
                            <span className="truncate font-medium text-neutral-700">
                                {r.learner_name || r.email || '—'}
                            </span>
                        </div>
                        {r.mobile && (
                            <a
                                href={`tel:${r.mobile}`}
                                className="inline-flex items-center gap-1 text-caption text-primary-500 hover:underline"
                                onClick={(e) => e.stopPropagation()}
                            >
                                <Phone size={12} />
                                {r.mobile}
                            </a>
                        )}
                        {r.risk_flagged && (
                            <div className="text-caption font-semibold text-danger-600">
                                {t('riskFlagged')}
                            </div>
                        )}
                    </div>
                ),
            },
            {
                id: 'missed',
                header: t('col.missed'),
                size: 180,
                cell: ({ row: { original: r } }) => (
                    <div className="min-w-0">
                        <div className="text-neutral-700">
                            {t('missedCount', { count: r.missed_count })}
                        </div>
                        <div
                            className="truncate text-caption text-neutral-500"
                            title={missedDatesText(r)}
                        >
                            {missedDatesText(r)}
                        </div>
                        {r.started_on && (
                            <div className="text-caption text-neutral-400">
                                {t('since', { date: formatDay(r.started_on), count: r.days })}
                            </div>
                        )}
                    </div>
                ),
            },
            {
                id: 'batch',
                header: t('col.batch'),
                size: 180,
                cell: ({ row: { original: r } }) => (
                    <div className="min-w-0">
                        <div className="truncate text-neutral-700" title={r.batch ?? ''}>
                            {r.batch || '—'}
                        </div>
                        {r.teachers.length > 0 && (
                            <div className="truncate text-caption text-neutral-500">
                                {r.teachers.join(', ')}
                            </div>
                        )}
                    </div>
                ),
            },
            {
                id: 'next',
                header: t('col.nextClass'),
                size: 160,
                cell: ({ row: { original: r } }) =>
                    r.next_class_at ? (
                        <div>
                            <div className="text-neutral-700">
                                {formatDateTime(r.next_class_at)}
                            </div>
                            <div className="text-caption text-neutral-500">
                                {formatRelative(r.next_class_at)}
                            </div>
                            {r.next_class_on_leave && (
                                <div className="text-caption font-semibold text-info-700">
                                    {t('onLeave')}
                                </div>
                            )}
                        </div>
                    ) : (
                        <span className="text-caption text-neutral-500">{t('noNextClass')}</span>
                    ),
            },
            {
                id: 'feedback',
                header: t('col.lastFeedback'),
                size: 220,
                cell: ({ row: { original: r } }) =>
                    r.last_feedback ? (
                        <div className="min-w-0">
                            <div className="line-clamp-2 text-neutral-700" title={r.last_feedback}>
                                {r.last_feedback}
                            </div>
                            <div className="truncate text-caption text-neutral-500">
                                {[
                                    r.last_feedback_by,
                                    r.last_feedback_at && formatDateTime(r.last_feedback_at),
                                ]
                                    .filter(Boolean)
                                    .join(' · ')}
                            </div>
                        </div>
                    ) : r.status === 'CLOSED' && r.closed_reason ? (
                        <span className="text-caption text-neutral-500">
                            {t(`closedReason.${r.closed_reason}`, {
                                defaultValue: r.closed_reason,
                            })}
                        </span>
                    ) : (
                        dash
                    ),
            },
            {
                id: 'action',
                header: '',
                size: 120,
                cell: ({ row: { original: r } }) => (
                    <MyButton
                        type="button"
                        buttonType={r.status === 'OPEN' ? 'primary' : 'secondary'}
                        scale="small"
                        onClick={(e) => {
                            e.stopPropagation();
                            setLogging(r);
                        }}
                    >
                        <PhoneCall size={14} />
                        {r.status === 'CLOSED' ? t('history') : t('logCall')}
                    </MyButton>
                ),
            },
        ];
    }, [t]);

    const totalPages = Math.max(1, Math.ceil(rows.length / PAGE_SIZE));
    const tableData = useMemo(
        () => ({
            content: rows.slice(page * PAGE_SIZE, (page + 1) * PAGE_SIZE),
            total_pages: totalPages,
            page_no: page,
            page_size: PAGE_SIZE,
            total_elements: rows.length,
            last: page >= totalPages - 1,
        }),
        [rows, page, totalPages]
    );

    const exportCsv = () => {
        if (rows.length === 0) {
            toast.info(t('export.none'));
            return;
        }
        const url = URL.createObjectURL(
            new Blob([`\uFEFF${followupsCsv(t, rows)}`], { type: 'text/csv;charset=utf-8' })
        );
        const link = document.createElement('a');
        link.href = url;
        link.download = `absence-follow-ups-${tab.toLowerCase()}.csv`;
        link.click();
        URL.revokeObjectURL(url);
        toast.success(t('export.done', { count: rows.length }));
    };

    const header = (
        <div className="flex flex-wrap items-start justify-between gap-3">
            <div className="min-w-0">
                <h2 className="text-h3 font-semibold text-neutral-700">{t('title')}</h2>
                <p className="text-body text-neutral-500">{t('subtitle')}</p>
            </div>
            <div className="flex flex-wrap items-center gap-2">
                <MyButton
                    buttonType="secondary"
                    scale="medium"
                    disable={list.isFetching}
                    onClick={() => void list.refetch()}
                >
                    <ArrowClockwise size={16} className={cn(list.isFetching && 'animate-spin')} />
                    {t('refresh')}
                </MyButton>
                <MyButton
                    buttonType="secondary"
                    scale="medium"
                    disable={!list.data?.enabled || rows.length === 0}
                    onClick={exportCsv}
                >
                    <DownloadSimple size={16} />
                    {t('export.button')}
                </MyButton>
            </div>
        </div>
    );

    if (list.isLoading) {
        return (
            <div className="space-y-4 px-2 pb-6 pt-2 sm:px-6">
                {header}
                <Skeleton className="h-10 w-72 rounded-lg" />
                <div className="space-y-2">
                    {Array.from({ length: 6 }).map((_, i) => (
                        <Skeleton key={i} className="h-12 rounded-md" />
                    ))}
                </div>
            </div>
        );
    }

    if (list.isError || !list.data) {
        return (
            <div className="space-y-4 px-2 pb-6 pt-2 sm:px-6">
                {header}
                <div className="flex flex-col items-center gap-3 rounded-lg border border-danger-200 bg-danger-50 px-4 py-12 text-center">
                    <WarningCircle size={32} className="text-danger-600" />
                    <p className="text-body text-danger-600">
                        {serverErrorMessage(list.error) || t('loadFailed')}
                    </p>
                    <MyButton buttonType="secondary" onClick={() => void list.refetch()}>
                        {t('retry')}
                    </MyButton>
                </div>
            </div>
        );
    }

    if (!list.data.enabled) {
        return (
            <div className="space-y-4 px-2 pb-6 pt-2 sm:px-6">
                {header}
                <div className="flex flex-col items-center gap-3 rounded-lg border border-neutral-200 bg-card px-4 py-16 text-center">
                    <BellSimpleSlash size={32} className="text-neutral-400" />
                    <p className="text-body font-medium text-neutral-700">{t('off.title')}</p>
                    <p className="max-w-md text-caption text-neutral-500">{t('off.text')}</p>
                    {isUserAdmin() && (
                        <MyButton
                            buttonType="primary"
                            onClick={() =>
                                navigate({
                                    to: '/settings',
                                    search: { selectedTab: 'absenceFollowup' },
                                })
                            }
                        >
                            {t('off.open')}
                            <ArrowRight size={16} />
                        </MyButton>
                    )}
                </div>
            </div>
        );
    }

    return (
        <div className="space-y-4 px-2 pb-6 pt-2 sm:px-6">
            {header}
            {list.data.count_from && (
                <p className="text-caption text-neutral-500">
                    {t('countingFrom', { date: formatDay(list.data.count_from) })}
                </p>
            )}

            <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="flex gap-1 rounded-lg bg-neutral-100 p-1" role="tablist">
                    {FOLLOWUP_TABS.map((key) => (
                        <button
                            key={key}
                            type="button"
                            role="tab"
                            aria-selected={tab === key}
                            onClick={() => setTab(key)}
                            className={cn(
                                'rounded-md px-3 py-1.5',
                                tab === key
                                    ? 'bg-white font-medium text-neutral-700 shadow-sm'
                                    : 'text-neutral-500 hover:text-neutral-700'
                            )}
                        >
                            <span className="text-body">
                                {t(`tab.${key}`, { count: counts[key] })}
                            </span>
                        </button>
                    ))}
                </div>
                <div className="relative w-full sm:w-96">
                    <MagnifyingGlass
                        size={16}
                        className="absolute start-3 top-1/2 -translate-y-1/2 text-neutral-400"
                    />
                    <Input
                        value={search}
                        onChange={(e) => setSearch(e.target.value)}
                        placeholder={t('search')}
                        aria-label={t('search')}
                        className="w-full ps-9"
                    />
                </div>
            </div>

            {chips.length > 1 && (
                <div
                    className="flex flex-wrap items-center gap-2"
                    role="group"
                    aria-label={t('stageFilter')}
                >
                    <button
                        type="button"
                        onClick={() => setStage(null)}
                        aria-pressed={stage === null}
                        className={cn(
                            'rounded-full px-3 py-1 text-caption ring-1',
                            stage === null
                                ? 'bg-primary-50 font-semibold text-primary-600 ring-primary-300'
                                : 'text-neutral-600 ring-neutral-200 hover:bg-neutral-50'
                        )}
                    >
                        {t('allStages')}
                    </button>
                    {chips.map((chip) => (
                        <button
                            key={chip}
                            type="button"
                            onClick={() => setStage(stage === chip ? null : chip)}
                            aria-pressed={stage === chip}
                            className={cn(
                                'rounded-full p-0.5 ring-2',
                                stage === chip ? 'ring-primary-400' : 'ring-transparent'
                            )}
                        >
                            <AbsenceStageBadge stage={chip} />
                        </button>
                    ))}
                </div>
            )}

            {tab === 'OPEN' && tabRows.length > 0 && (
                <p className="text-caption text-neutral-500">{t('stageLegend')}</p>
            )}

            {rows.length === 0 ? (
                <p className="rounded-lg border border-neutral-200 bg-white p-12 text-center text-body text-neutral-500">
                    {tabRows.length > 0 ? t('noMatch') : t(`empty.${tab}`)}
                </p>
            ) : (
                <div className="space-y-4">
                    <MyTable<AbsenceFollowup>
                        key={tab}
                        data={tableData}
                        columns={columns}
                        isLoading={false}
                        error={null}
                        currentPage={page}
                        fillContainer
                    />
                    {totalPages > 1 && (
                        <MyPagination
                            currentPage={page}
                            totalPages={totalPages}
                            onPageChange={setPage}
                            totalElements={rows.length}
                            pageSize={PAGE_SIZE}
                        />
                    )}
                </div>
            )}

            <LogCallDialog row={logging} onClose={() => setLogging(null)} />
        </div>
    );
}
