import { useMemo, useState, useEffect, useRef } from 'react';
import { useQuery, keepPreviousData } from '@tanstack/react-query';
import dayjs from 'dayjs';
import { useTranslation } from 'react-i18next';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import {
    fetchInstituteAdjustmentHistory,
    getInstituteAdjustmentHistoryQueryKey,
} from '@/services/manage-finances';
import {
    EnrichedAdjustmentHistoryDTO,
    InstituteAdjustmentHistoryFilter,
} from '@/types/manage-finances';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import { Segmented } from '@/components/design-system/segmented';
import { MyButton } from '@/components/design-system/button';
import { MyPagination } from '@/components/design-system/pagination';
import { Input } from '@/components/ui/input';
import { SearchField } from '@/components/design-system/search-field';
import { rupees } from '@/routes/financial-management/pay-installments/-components/parts';

const EVENT_TONE: Record<string, StatusTone> = {
    SUBMITTED: 'info',
    APPROVED: 'success',
    REJECTED: 'danger',
    RETRACTED: 'neutral',
};

/** SUBMITTED -> "Submitted" */
const inWords = (code: string) => code.charAt(0) + code.slice(1).toLowerCase();

const PAGE_SIZE = 20;

type AdjustmentTypeFilter = 'ALL' | 'CONCESSION' | 'PENALTY';

interface AdjustmentHistoryListProps {
    /**
     * Pre-applied event type filter. Tabs pass e.g. ['APPROVED'] to scope the list
     * to that status. 'All History' tab passes undefined for unfiltered.
     */
    eventTypes?: ('SUBMITTED' | 'APPROVED' | 'REJECTED' | 'RETRACTED')[];
    /**
     * Pre-applied resulting_status filter. The Pending-history view would pass
     * ['PENDING_FOR_APPROVAL'] for example. Optional.
     */
    resultingStatuses?: ('PENDING_FOR_APPROVAL' | 'APPROVED' | 'REJECTED' | 'RETRACTED')[];
}

export function AdjustmentHistoryList({
    eventTypes,
    resultingStatuses,
}: AdjustmentHistoryListProps) {
    const { t } = useTranslation('financialManagementAdjustmentHistoryList');
    const [page, setPage] = useState(0);

    const [studentSearchInput, setStudentSearchInput] = useState('');
    const [studentSearch, setStudentSearch] = useState('');
    const debounceRef = useRef<ReturnType<typeof setTimeout>>();
    useEffect(() => {
        debounceRef.current = setTimeout(() => {
            setStudentSearch(studentSearchInput.trim());
            setPage(0);
        }, 300);
        return () => clearTimeout(debounceRef.current);
    }, [studentSearchInput]);

    const [adjustmentTypeFilter, setAdjustmentTypeFilter] =
        useState<AdjustmentTypeFilter>('ALL');
    const [startDate, setStartDate] = useState('');
    const [endDate, setEndDate] = useState('');

    // Reset to first page whenever an on-screen filter changes
    useEffect(() => {
        setPage(0);
    }, [adjustmentTypeFilter, startDate, endDate, eventTypes, resultingStatuses]);

    const filter = useMemo<InstituteAdjustmentHistoryFilter>(
        () => ({
            page,
            size: PAGE_SIZE,
            event_types: eventTypes,
            resulting_statuses: resultingStatuses,
            adjustment_types:
                adjustmentTypeFilter === 'ALL' ? undefined : [adjustmentTypeFilter],
            start_date: startDate || undefined,
            end_date: endDate || undefined,
            student_search: studentSearch || undefined,
        }),
        [
            page,
            eventTypes,
            resultingStatuses,
            adjustmentTypeFilter,
            startDate,
            endDate,
            studentSearch,
        ]
    );

    const { data, isLoading, error } = useQuery({
        queryKey: getInstituteAdjustmentHistoryQueryKey(filter),
        queryFn: () => fetchInstituteAdjustmentHistory(filter),
        placeholderData: keepPreviousData,
        staleTime: 15000,
    });

    const totalPages = data?.total_pages ?? data?.totalPages ?? 0;
    const totalElements = data?.total_elements ?? data?.totalElements ?? 0;
    const hasActiveFilters =
        adjustmentTypeFilter !== 'ALL' || startDate || endDate || studentSearch;

    const clearFilters = () => {
        setAdjustmentTypeFilter('ALL');
        setStartDate('');
        setEndDate('');
        setStudentSearchInput('');
        setStudentSearch('');
    };

    return (
        <div className="space-y-4">
            <div className="flex flex-wrap items-center gap-2">
                <SearchField
                    placeholder={t('searchPlaceholder')}
                    aria-label={t('searchPlaceholder')}
                    value={studentSearchInput}
                    onChange={(e) => setStudentSearchInput(e.target.value)}
                />
                <Segmented<AdjustmentTypeFilter>
                    label={t('table.type')}
                    value={adjustmentTypeFilter}
                    onChange={setAdjustmentTypeFilter}
                    options={[
                        { value: 'ALL', label: t('filters.allTypes') },
                        { value: 'CONCESSION', label: t('adjustmentType.concession') },
                        { value: 'PENALTY', label: t('adjustmentType.penalty') },
                    ]}
                />
                <label className="flex items-center gap-1.5 text-caption text-neutral-600">
                    {t('filters.from')}
                    <Input
                        type="date"
                        value={startDate}
                        onChange={(e) => setStartDate(e.target.value)}
                        className="w-auto"
                    />
                </label>
                <label className="flex items-center gap-1.5 text-caption text-neutral-600">
                    {t('filters.to')}
                    <Input
                        type="date"
                        value={endDate}
                        onChange={(e) => setEndDate(e.target.value)}
                        className="w-auto"
                    />
                </label>
                {hasActiveFilters && (
                    <MyButton buttonType="text" onClick={clearFilters}>
                        {t('clear')}
                    </MyButton>
                )}
            </div>

            {/* List */}
            {isLoading && !data && (
                <div className="flex h-48 items-center justify-center">
                    <DashboardLoader />
                </div>
            )}

            {error && (
                <ErrorState
                    title={t('errors.unableToLoad')}
                    message={error instanceof Error ? error.message : t('errors.tryAgain')}
                />
            )}

            {data && data.content.length === 0 && (
                <EmptyState
                    title={t('empty.noActivity')}
                    description={
                        hasActiveFilters ? t('empty.tryClearingFilters') : t('empty.noActivityYet')
                    }
                />
            )}

            {data && data.content.length > 0 && (
                <div className="overflow-hidden rounded-xl border border-neutral-200">
                    <Table className="min-w-[900px]">
                            <TableHeader>
                                <TableRow className="hover:bg-transparent">
                                    <TableHead>
                                        {t('table.date')}
                                    </TableHead>
                                    <TableHead>
                                        {t('table.student')}
                                    </TableHead>
                                    <TableHead>
                                        {t('table.feeType')}
                                    </TableHead>
                                    <TableHead>
                                        {t('table.type')}
                                    </TableHead>
                                    <TableHead className="text-end">
                                        {t('table.amount')}
                                    </TableHead>
                                    <TableHead>
                                        {t('table.event')}
                                    </TableHead>
                                    <TableHead>
                                        {t('table.by')}
                                    </TableHead>
                                    <TableHead>
                                        {t('table.reason')}
                                    </TableHead>
                                </TableRow>
                            </TableHeader>
                            <TableBody>
                                {data.content.map((evt: EnrichedAdjustmentHistoryDTO) => {
                                    const isPenalty = evt.adjustment_type === 'PENALTY';
                                    return (
                                        <TableRow
                                            key={evt.id}
                                        >
                                            <TableCell className="whitespace-nowrap">
                                                {dayjs(evt.created_at).format('D MMM YYYY, HH:mm')}
                                            </TableCell>
                                            <TableCell className="font-medium text-neutral-900">
                                                <div>{evt.student_name || evt.student_user_id || '\u2014'}</div>
                                                {evt.student_phone && (
                                                    <div className="text-caption font-normal text-neutral-600">
                                                        {evt.student_phone}
                                                    </div>
                                                )}
                                            </TableCell>
                                            <TableCell>
                                                {evt.fee_type_name || '\u2014'}
                                                {evt.cpo_name && (
                                                    <div className="text-caption text-neutral-600">
                                                        {evt.cpo_name}
                                                    </div>
                                                )}
                                            </TableCell>
                                            <TableCell>
                                                <StatusPill tone={isPenalty ? 'danger' : 'success'} dot={false}>
                                                    {isPenalty ? t('adjustmentType.penalty') : t('adjustmentType.concession')}
                                                </StatusPill>
                                            </TableCell>
                                            <TableCell className="text-end font-medium tabular-nums">
                                                {isPenalty ? '+' : '-'}
                                                {rupees(evt.amount)}
                                            </TableCell>
                                            <TableCell>
                                                <StatusPill tone={EVENT_TONE[evt.event_type] ?? 'neutral'}>
                                                    {inWords(evt.event_type)}
                                                </StatusPill>
                                            </TableCell>
                                            <TableCell>
                                                {evt.actor_name || evt.actor_user_id}
                                            </TableCell>
                                            <TableCell
                                                className="max-w-64 truncate"
                                                title={evt.reason ?? ''}
                                            >
                                                {evt.reason || '\u2014'}
                                            </TableCell>
                                        </TableRow>
                                    );
                                })}
                            </TableBody>
                        </Table>

                    {totalPages > 1 && (
                        <div className="border-t border-neutral-200 px-4 py-3">
                            <MyPagination
                                currentPage={page}
                                totalPages={totalPages}
                                totalElements={totalElements}
                                pageSize={PAGE_SIZE}
                                onPageChange={setPage}
                            />
                        </div>
                    )}
                </div>
            )}
        </div>
    );
}
