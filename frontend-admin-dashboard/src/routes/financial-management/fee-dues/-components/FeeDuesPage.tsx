import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useQuery } from '@tanstack/react-query';
import { isAxiosError } from 'axios';
import { toast } from 'sonner';
import type { ColumnDef } from '@tanstack/react-table';
import {
    ArrowClockwise,
    DownloadSimple,
    LockKey,
    MagnifyingGlass,
    WarningCircle,
} from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyTable } from '@/components/design-system/table';
import { MyPagination } from '@/components/design-system/pagination';
import { StatusChip } from '@/components/design-system/status-chips';
import { AbsenceStageBadge } from '@/components/shared/absence-stage-badge';
import { useAbsenceStages } from '@/services/absence-followup';
import { Input } from '@/components/ui/input';
import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';
import { useStudentSidebar } from '@/routes/manage-students/students-list/-context/selected-student-sidebar-context';
import type { StudentTable } from '@/types/student-table-types';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { resolveInstituteCurrency } from '@/utils/institute-currency';
import { serverErrorMessage } from '@/services/payment-logs';
import { formatDay, money } from '@/routes/financial-management/student-fees/-utils/fees';
import { fetchFeeDues, type FeeDue } from '../-services/fee-dues';
import { duesCsv, holdText, matchesSearch, totalsText, type DuesTab } from '../-utils/fee-dues';

const PAGE_SIZE = 50;
const TABS: DuesTab[] = ['overdue', 'due_today'];

const isForbidden = (error: unknown) => isAxiosError(error) && error.response?.status === 403;

export function FeeDuesPage() {
    const { t } = useTranslation('feeDues');
    const instituteDetails = useInstituteDetailsStore((s) => s.instituteDetails);
    const currency = resolveInstituteCurrency(instituteDetails) || '';
    const { openOverlay } = useStudentSidebar();

    const [tab, setTab] = useState<DuesTab>('overdue');
    const [search, setSearch] = useState('');
    const [page, setPage] = useState(0);

    const dues = useQuery({
        queryKey: ['fee-dues', instituteDetails?.id],
        queryFn: fetchFeeDues,
        staleTime: 60_000,
        retry: (count, error) => !isForbidden(error) && count < 1,
    });

    useEffect(() => setPage(0), [tab, search]);

    const tabRows = useMemo(
        () => (tab === 'overdue' ? dues.data?.overdue : dues.data?.due_today) ?? [],
        [dues.data, tab]
    );
    const rows = useMemo(() => tabRows.filter((row) => matchesSearch(row, search)), [tabRows, search]);

    const openLearner = (row: FeeDue) => {
        if (!row.user_id) return;
        // The overlay loads the rest of the profile from the user id; this only seeds the header.
        openOverlay({
            id: row.user_id,
            user_id: row.user_id,
            full_name: row.learner_name ?? '',
            email: row.email ?? '',
            mobile_number: row.mobile ?? '',
            status: 'INACTIVE',
        } as unknown as StudentTable);
    };

    const totalPages = Math.max(1, Math.ceil(rows.length / PAGE_SIZE));
    const visibleRows = useMemo(
        () => rows.slice(page * PAGE_SIZE, (page + 1) * PAGE_SIZE),
        [rows, page]
    );
    // Absence follow-up stage of the learners on screen (one call; nothing while the feature is off).
    const absence = useAbsenceStages(visibleRows.map((r) => r.user_id));
    const absenceStages = absence.data?.enabled ? absence.data.stages : undefined;

    const columns = useMemo<ColumnDef<FeeDue>[]>(() => {
        const dash = <span className="text-neutral-400">—</span>;
        return [
            {
                id: 'student',
                header: t('col.student'),
                size: 220,
                cell: ({ row: { original: r } }) => (
                    <div className="min-w-0">
                        <div className="flex min-w-0 items-center gap-2">
                            <span className="truncate font-medium text-neutral-700">
                                {r.learner_name || r.email || r.mobile || '—'}
                            </span>
                            {absenceStages?.[r.user_id]?.[0] && (
                                <AbsenceStageBadge
                                    stage={absenceStages[r.user_id]![0]!.stage}
                                    missedCount={absenceStages[r.user_id]![0]!.missed_count}
                                />
                            )}
                        </div>
                        <div className="truncate text-caption text-neutral-500">
                            {[r.email, r.mobile].filter(Boolean).join(' · ')}
                        </div>
                    </div>
                ),
            },
            {
                id: 'invoice',
                header: t('col.invoice'),
                size: 150,
                cell: ({ row: { original: r } }) =>
                    r.kind === 'MEMBERSHIP' ? (
                        <div>
                            {dash}
                            <div className="text-caption text-neutral-500">{t('membership')}</div>
                        </div>
                    ) : (
                        <div className="min-w-0">
                            <div className="truncate text-neutral-700">
                                {r.invoice_number || '—'}
                            </div>
                            {r.description && (
                                <div
                                    className="truncate text-caption text-neutral-500"
                                    title={r.description}
                                >
                                    {r.description}
                                </div>
                            )}
                        </div>
                    ),
            },
            {
                id: 'amount',
                header: t('col.amount'),
                size: 120,
                cell: ({ row: { original: r } }) => (
                    <span
                        className={cn(
                            'font-semibold tabular-nums',
                            tab === 'overdue' ? 'text-danger-600' : 'text-neutral-700'
                        )}
                    >
                        {money(r.amount, r.currency, currency)}
                    </span>
                ),
            },
            {
                id: 'due_date',
                header: t('col.dueDate'),
                size: 120,
                cell: ({ row: { original: r } }) => (
                    <span className="text-neutral-600">{formatDay(r.due_date)}</span>
                ),
            },
            ...(tab === 'overdue'
                ? [
                      {
                          id: 'days_overdue',
                          header: t('col.daysOverdue'),
                          size: 110,
                          cell: ({ row: { original: r } }) => (
                              <span className="tabular-nums text-danger-600">
                                  {t('days', { count: r.days_overdue })}
                              </span>
                          ),
                      } as ColumnDef<FeeDue>,
                  ]
                : []),
            {
                id: 'reminders',
                header: t('col.reminders'),
                size: 170,
                cell: ({ row: { original: r } }) => {
                    const held = holdText(t, r);
                    return held ? (
                        <StatusChip
                            text={held}
                            textSize="text-caption"
                            status="WARNING"
                            showIcon={false}
                        />
                    ) : (
                        dash
                    );
                },
            },
        ];
    }, [t, tab, currency, absenceStages]);

    const tableData = useMemo(
        () => ({
            content: visibleRows,
            total_pages: totalPages,
            page_no: page,
            page_size: PAGE_SIZE,
            total_elements: rows.length,
            last: page >= totalPages - 1,
        }),
        [rows, visibleRows, page, totalPages]
    );

    const exportCsv = () => {
        if (rows.length === 0) {
            toast.info(t('export.none'));
            return;
        }
        const url = URL.createObjectURL(
            new Blob([`﻿${duesCsv(t, rows, tab)}`], { type: 'text/csv;charset=utf-8' })
        );
        const link = document.createElement('a');
        link.href = url;
        link.download = `fee-dues-${tab === 'overdue' ? 'overdue' : 'due-today'}-${dues.data?.today || 'today'}.csv`;
        link.click();
        URL.revokeObjectURL(url);
        toast.success(t('export.done', { count: rows.length }));
    };

    if (dues.isError && isForbidden(dues.error)) {
        return (
            <div className="flex flex-col items-center gap-3 px-4 py-20 text-center">
                <LockKey size={32} className="text-neutral-400" />
                <p className="text-body font-medium text-neutral-700">{t('noAccess.title')}</p>
                <p className="text-caption text-neutral-500">{t('noAccess.text')}</p>
            </div>
        );
    }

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
                    disable={dues.isFetching}
                    onClick={() => void dues.refetch()}
                >
                    <ArrowClockwise size={16} className={cn(dues.isFetching && 'animate-spin')} />
                    {t('refresh')}
                </MyButton>
                <MyButton
                    buttonType="secondary"
                    scale="medium"
                    disable={!dues.data || rows.length === 0}
                    onClick={exportCsv}
                >
                    <DownloadSimple size={16} />
                    {t('export.button')}
                </MyButton>
            </div>
        </div>
    );

    if (dues.isLoading) {
        return (
            <div className="space-y-4 px-2 pb-6 pt-2 sm:px-6">
                {header}
                <Skeleton className="h-10 w-72 rounded-lg" />
                <Skeleton className="h-5 w-56 rounded-md" />
                <div className="space-y-2">
                    {Array.from({ length: 6 }).map((_, i) => (
                        <Skeleton key={i} className="h-12 rounded-md" />
                    ))}
                </div>
            </div>
        );
    }

    if (dues.isError || !dues.data) {
        return (
            <div className="space-y-4 px-2 pb-6 pt-2 sm:px-6">
                {header}
                <div className="flex flex-col items-center gap-3 rounded-lg border border-danger-200 bg-danger-50 px-4 py-12 text-center">
                    <WarningCircle size={32} className="text-danger-600" />
                    <p className="text-body text-danger-600">
                        {serverErrorMessage(dues.error) || t('loadFailed')}
                    </p>
                    <MyButton buttonType="secondary" onClick={() => void dues.refetch()}>
                        {t('retry')}
                    </MyButton>
                </div>
            </div>
        );
    }

    const counts: Record<DuesTab, number> = {
        overdue: dues.data.overdue.length,
        due_today: dues.data.due_today.length,
    };

    return (
        <div className="space-y-4 px-2 pb-6 pt-2 sm:px-6">
            {header}

            <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="flex gap-1 rounded-lg bg-neutral-100 p-1" role="tablist">
                    {TABS.map((key) => (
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

            {tabRows.length > 0 && (
                <p className="text-body text-neutral-600">
                    {t(tab === 'overdue' ? 'summary.overdue' : 'summary.due_today', {
                        count: rows.length,
                        total: totalsText(rows, currency),
                    })}
                </p>
            )}

            {rows.length === 0 ? (
                <p className="rounded-lg border border-neutral-200 bg-white p-12 text-center text-body text-neutral-500">
                    {tabRows.length > 0
                        ? t('noMatch')
                        : tab === 'overdue'
                          ? t('empty.overdue')
                          : t('empty.due_today')}
                </p>
            ) : (
                <div className="space-y-4">
                    <MyTable<FeeDue>
                        key={tab}
                        data={tableData}
                        columns={columns}
                        isLoading={false}
                        error={null}
                        currentPage={page}
                        fillContainer
                        onCellClick={(row) => openLearner(row)}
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
        </div>
    );
}
