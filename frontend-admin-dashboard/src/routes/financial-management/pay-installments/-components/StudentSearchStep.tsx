import { useState, useMemo, useCallback, useRef, useEffect } from 'react';
import { ColumnDef } from '@tanstack/react-table';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { MyTable, TableData } from '@/components/design-system/table';
import { MyPagination } from '@/components/design-system/pagination';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import {
    FeeSearchFilterDTO,
    FinancalManagementPaginatedResponse,
    StudentFeePaymentRowDTO,
} from '@/types/manage-finances';
import { cn } from '@/lib/utils';
import { fetchManageFinancesLogs, getManageFinancesQueryKey } from '@/services/manage-finances';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { RoleTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { FeeStatusPill, rupees } from './parts';
import { SearchField } from '@/components/design-system/search-field';

// ─── Component ──────────────────────────────────────────────────────────────

interface StudentSearchStepProps {
    onSelectStudent: (student: StudentFeePaymentRowDTO) => void;
}

export function StudentSearchStep({ onSelectStudent }: StudentSearchStepProps) {
    const { t } = useTranslation('financialManagementStudentSearchStep');
    const learnerTerm = getTerminology(RoleTerms.Learner, SystemTerms.Learner);
    const { getDetailsFromPackageSessionId, instituteDetails } = useInstituteDetailsStore();

    const [filter, setFilter] = useState<FeeSearchFilterDTO>({
        page: 0,
        size: 10,
        sortBy: 'studentName',
        sortDirection: 'ASC',
        filters: {},
    });

    const [searchInput, setSearchInput] = useState('');
    const debounceRef = useRef<ReturnType<typeof setTimeout>>();

    useEffect(() => {
        debounceRef.current = setTimeout(() => {
            setFilter((prev) => ({
                ...prev,
                page: 0,
                filters: { ...prev.filters, studentSearchQuery: searchInput || undefined },
            }));
        }, 300);
        return () => clearTimeout(debounceRef.current);
    }, [searchInput]);

    const { data, isLoading, isFetching, error, refetch } = useQuery({
        queryKey: getManageFinancesQueryKey(filter),
        queryFn: () => fetchManageFinancesLogs(filter),
        staleTime: 30000,
    });

    const getPackageName = useCallback(
        (id: string) => {
            let details = getDetailsFromPackageSessionId({ packageSessionId: id });
            if (!details && instituteDetails?.batches_for_sessions) {
                details =
                    instituteDetails.batches_for_sessions.find(
                        (batch: any) => batch.package_dto?.id === id || batch.id === id
                    ) || null;
            }
            if (details) {
                const pkg = (details as any).package_dto?.package_name || '';
                const lvl = (details as any).level?.level_name || '';
                if (pkg && lvl) return `${pkg} - ${lvl}`;
                if (pkg) return pkg;
            }
            return id;
        },
        [getDetailsFromPackageSessionId, instituteDetails]
    );

    const tableData: TableData<StudentFeePaymentRowDTO> | undefined = useMemo(() => {
        if (!data) return undefined;
        const d = data as any;
        return {
            content: d.content || [],
            total_pages: d.totalPages ?? d.total_pages ?? 0,
            page_no: d.number ?? d.page_no ?? d.page ?? 0,
            page_size: d.size ?? d.page_size ?? 10,
            total_elements: d.totalElements ?? d.total_elements ?? 0,
            last: d.last ?? false,
        };
    }, [data]);

    const columns = useMemo<ColumnDef<StudentFeePaymentRowDTO>[]>(
        () => [
            {
                id: 'student',
                header: getTerminology(RoleTerms.Learner, SystemTerms.Learner),
                accessorFn: (row) => row.student_name || '',
                cell: ({ row }) => {
                    const r = row.original;
                    return (
                        <div className="min-w-36 space-y-0.5">
                            <div className="font-medium text-neutral-900">
                                {r.student_name || '\u2014'}
                            </div>
                            {r.phone && (
                                <div className="text-caption text-neutral-600">{r.phone}</div>
                            )}
                        </div>
                    );
                },
                size: 240,
            },
            {
                id: 'package',
                header: t('table.coursePackage'),
                accessorFn: (row) => {
                    const ids = row.package_session_ids || [];
                    return ids.length ? ids.map((id) => getPackageName(id)).join(', ') : '\u2014';
                },
                cell: ({ row }) => {
                    const ids = row.original.package_session_ids || [];
                    const names = ids.map((id) => getPackageName(id));
                    const display = names.length > 0 ? names.join(', ') : '\u2014';
                    return (
                        <div className="truncate text-body text-neutral-800" title={display}>
                            {display}
                        </div>
                    );
                },
                size: 320,
            },
            {
                id: 'dueAmount',
                header: t('table.due'),
                accessorFn: (row) => row.due_amount ?? 0,
                cell: ({ row }) => {
                    const due = row.original.due_amount ?? 0;
                    return <div className="tabular-nums text-neutral-900">{rupees(due)}</div>;
                },
                size: 140,
            },
            {
                id: 'overdueAmount',
                header: t('table.overdue'),
                accessorFn: (row) => row.overdue_amount ?? 0,
                cell: ({ row }) => {
                    const od = row.original.overdue_amount ?? 0;
                    return (
                        <div
                            className={cn(
                                'tabular-nums',
                                od > 0 ? 'font-medium text-danger-600' : 'text-neutral-900'
                            )}
                        >
                            {rupees(od)}
                        </div>
                    );
                },
                size: 140,
            },
            {
                id: 'status',
                header: t('table.status'),
                accessorFn: (row) => row.status || '',
                cell: ({ row }) => <FeeStatusPill status={row.original.status} />,
                size: 130,
            },
        ],
        [getPackageName, t]
    );

    const handlePageChange = (page: number) => {
        setFilter((prev) => ({ ...prev, page }));
    };

    return (
        <div className="space-y-4">
            <div className="flex flex-wrap items-center gap-3">
                <SearchField
                    placeholder={t('searchPlaceholder')}
                    aria-label={t('redesign.findTitle', { learner: learnerTerm.toLowerCase() })}
                    value={searchInput}
                    onChange={(e) => setSearchInput(e.target.value)}
                />
                <p className="text-caption text-neutral-600">
                    {t('pickHint', { learner: learnerTerm.toLowerCase() })}
                </p>
            </div>

            {isLoading && (
                <div className="flex h-48 items-center justify-center">
                    <DashboardLoader />
                </div>
            )}

            {error && (
                <ErrorState
                    title={t('errors.unableToLoad')}
                    message={error instanceof Error ? error.message : t('errors.tryAgain')}
                    onRetry={() => void refetch()}
                    retrying={isFetching}
                />
            )}

            {!isLoading && !error && tableData && tableData.content.length === 0 && (
                <EmptyState
                    title={t('empty.noStudentsFound')}
                    description={t('empty.trySearching')}
                />
            )}

            {!isLoading && !error && tableData && tableData.content.length > 0 && (
                <>
                    <MyTable
                        data={tableData}
                        columns={columns}
                        isLoading={false}
                        error={null}
                        currentPage={filter.page}
                        scrollable={true}
                        enableColumnResizing={true}
                        enableColumnPinning={false}
                        onCellClick={(row: StudentFeePaymentRowDTO) => {
                            onSelectStudent(row);
                        }}
                    />
                    <MyPagination
                        currentPage={filter.page}
                        totalPages={tableData.total_pages}
                        onPageChange={handlePageChange}
                        totalElements={tableData.total_elements}
                        pageSize={tableData.page_size}
                    />
                </>
            )}
        </div>
    );
}
