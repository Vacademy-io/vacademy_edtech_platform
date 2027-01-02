import { useState, useMemo, useCallback } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { ColumnDef } from '@tanstack/react-table';
import { MyTable, TableData } from '@/components/design-system/table';
import { MyPagination } from '@/components/design-system/pagination';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { Eye, CaretDown, CaretRight } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import {
    FinancalManagementPaginatedResponse,
    StudentFeePaymentRowDTO,
    InstallmentDetailDTO,
} from '@/types/manage-finances';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { InstallmentDetailsModal } from './InstallmentDetailsModal';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { RoleTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import {
    fetchInstallmentDetails,
    getInstallmentDetailsQueryKey,
} from '@/services/manage-finances';
import { useInstituteCentres } from '../-hooks/useInstituteCentres';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { Meter } from '@/components/design-system/meter';
import { SectionCard } from '@/components/design-system/section-card';
import { FeeStatusPill, rupees } from '../../pay-installments/-components/parts';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';

// ─── Props ──────────────────────────────────────────────────────────────────

interface ManageFinancesTableProps {
    data: FinancalManagementPaginatedResponse | undefined;
    isLoading: boolean;
    error: unknown;
    currentPage: number;
    onPageChange: (page: number) => void;
    isFeeTypeFiltered?: boolean;
}

// ─── Helpers ────────────────────────────────────────────────────────────────

function buildInstallmentStatusColors(
    t: TFunction
): Record<string, { bg: string; label: string }> {
    return {
        PAID: { bg: 'bg-success-500', label: t('installmentStatus.paid') },
        PARTIAL_PAID: { bg: 'bg-warning-500', label: t('installmentStatus.partial') },
        OVERDUE: { bg: 'bg-danger-500', label: t('installmentStatus.overdue') },
        PENDING: { bg: 'bg-neutral-200', label: t('installmentStatus.pending') },
        WAIVED: { bg: 'bg-info-500', label: t('installmentStatus.waived') },
    };
}

// ─── Percentage Progress Bar (parent row) ──────────────────────────────────

function PercentageProgressBar({
    paid,
    due,
    overdue,
    total,
}: {
    paid: number;
    due: number;
    overdue: number;
    total: number;
}) {
    const { t } = useTranslation('financialManagementManageFinancesTable');
    if (total <= 0) return <span className="text-neutral-400">—</span>;

    const share = (part: number) => Math.round((part / total) * 100);
    const paidPct = share(paid);

    return (
        <div
            className="flex items-center gap-2"
            title={[
                t('progressBar.paidTooltip', { percent: paidPct }),
                t('progressBar.dueTooltip', { percent: share(due) }),
                overdue > 0 && t('progressBar.overdueTooltip', { percent: share(overdue) }),
            ]
                .filter(Boolean)
                .join(' · ')}
        >
            <Meter value={paidPct} tone="success" className="w-14 shrink-0" />
            <span className="text-caption tabular-nums text-neutral-600">{paidPct}%</span>
        </div>
    );
}

// ─── Installment Progress Bar (per fee type in expanded row) ───────────────

function InstallmentProgressBar({ statuses }: { statuses: string[] }) {
    const { t } = useTranslation('financialManagementManageFinancesTable');
    if (!statuses || statuses.length === 0) return <span className="text-neutral-400">—</span>;

    const statusColors = buildInstallmentStatusColors(t);

    return (
        <div className="flex min-w-20 max-w-40 items-center gap-0.5">
            {statuses.map((status, idx) => {
                const config = statusColors[status] || statusColors['PENDING']!;
                return (
                    <div
                        key={idx}
                        className={cn(
                            'group relative h-5 flex-1 cursor-default rounded-sm',
                            config.bg
                        )}
                    >
                        <div className="pointer-events-none absolute bottom-full left-1/2 z-50 mb-1.5 hidden -translate-x-1/2 group-hover:block">
                            <div className="whitespace-nowrap rounded bg-neutral-800 px-2 py-1 text-caption font-medium text-white shadow-lg">
                                {t('installmentTooltip', { number: idx + 1, label: config.label })}
                            </div>
                        </div>
                    </div>
                );
            })}
        </div>
    );
}

// ─── Expanded Row Content ──────────────────────────────────────────────────

interface FeeTypeGroup {
    feeTypeName: string;
    totalExpected: number;
    totalPaid: number;
    totalDue: number;
    totalOverdue: number;
    installmentStatuses: string[];
}

function groupByFeeType(installments: InstallmentDetailDTO[]): FeeTypeGroup[] {
    const map = new Map<string, FeeTypeGroup>();
    for (const inst of installments) {
        const key = inst.fee_type_name;
        let group = map.get(key);
        if (!group) {
            group = {
                feeTypeName: key,
                totalExpected: 0,
                totalPaid: 0,
                totalDue: 0,
                totalOverdue: 0,
                installmentStatuses: [],
            };
            map.set(key, group);
        }
        group.totalExpected += inst.amount_expected;
        group.totalPaid += inst.amount_paid;
        const instDue = inst.due_amount ?? 0;
        if (inst.status === 'OVERDUE') {
            group.totalOverdue += instDue;
        } else {
            group.totalDue += instDue;
        }
        group.installmentStatuses.push(inst.status);
    }
    return Array.from(map.values());
}

function ExpandedRowContent({ studentId, cpoId }: { studentId: string; cpoId: string }) {
    const { t } = useTranslation('financialManagementManageFinancesTable');
    const { data, isLoading, error } = useQuery({
        queryKey: getInstallmentDetailsQueryKey(studentId, cpoId),
        queryFn: () => fetchInstallmentDetails(studentId, cpoId),
        enabled: !!studentId && !!cpoId,
        staleTime: 30000,
    });

    if (isLoading) {
        return (
            <div className="flex items-center justify-center py-4">
                <DashboardLoader />
            </div>
        );
    }

    if (error) {
        return (
            <div className="px-6 py-3 text-sm text-danger-600">{t('expandedRow.loadFailed')}</div>
        );
    }

    if (!data || data.length === 0) {
        return (
            <div className="px-6 py-3 text-sm text-neutral-500">
                {t('expandedRow.noInstallments')}
            </div>
        );
    }

    const feeTypeGroups = groupByFeeType(data);
    const statusColors = buildInstallmentStatusColors(t);

    return (
        <div className="px-6 py-3 space-y-2">
            {/* Legend */}
            <div className="mb-1 flex items-center gap-4">
                <span className="text-caption font-medium text-neutral-500">
                    {t('legend.installmentStatus')}
                </span>
                {Object.entries(statusColors).map(([key, config]) => (
                    <div key={key} className="flex items-center gap-1">
                        <span className={cn('inline-block size-2.5 rounded-sm', config.bg)} />
                        <span className="text-caption text-neutral-500">{config.label}</span>
                    </div>
                ))}
            </div>

            {/* Fee type rows */}
            <div className="overflow-hidden rounded-xl border border-neutral-200">
                <Table>
                    <TableHeader className="bg-neutral-50">
                        <TableRow>
                            <TableHead>
                                {t('expandedRow.columns.feeType')}
                            </TableHead>
                            <TableHead>
                                {t('expandedRow.columns.expected')}
                            </TableHead>
                            <TableHead>
                                {t('expandedRow.columns.paid')}
                            </TableHead>
                            <TableHead>
                                {t('expandedRow.columns.due')}
                            </TableHead>
                            <TableHead>
                                {t('expandedRow.columns.overdue')}
                            </TableHead>
                            <TableHead className="min-w-36">
                                {t('expandedRow.columns.installments')}
                            </TableHead>
                        </TableRow>
                    </TableHeader>
                    <TableBody>
                        {feeTypeGroups.map((group) => (
                            <TableRow key={group.feeTypeName}>
                                <TableCell className="font-semibold">
                                    {group.feeTypeName}
                                </TableCell>
                                <TableCell>
                                    {rupees(group.totalExpected)}
                                </TableCell>
                                <TableCell className="font-semibold">
                                    {rupees(group.totalPaid)}
                                </TableCell>
                                <TableCell className="font-semibold">
                                    {group.totalDue > 0 ? rupees(group.totalDue) : '—'}
                                </TableCell>
                                <TableCell className="font-semibold">
                                    {group.totalOverdue > 0
                                        ? rupees(group.totalOverdue)
                                        : '—'}
                                </TableCell>
                                <TableCell>
                                    <InstallmentProgressBar
                                        statuses={group.installmentStatuses}
                                    />
                                </TableCell>
                            </TableRow>
                        ))}
                    </TableBody>
                </Table>
            </div>
        </div>
    );
}

// ─── Component ──────────────────────────────────────────────────────────────

export function ManageFinancesTable({
    data,
    isLoading,
    error,
    currentPage,
    onPageChange,
    isFeeTypeFiltered = false,
}: ManageFinancesTableProps) {
    const { t } = useTranslation('financialManagementManageFinancesTable');
    const { getDetailsFromPackageSessionId, instituteDetails } = useInstituteDetailsStore();

    // Centre column: shown only when the institute has centres.
    const { centres, hasCentres, centreTerm } = useInstituteCentres();
    const centreNameById = useMemo(
        () => new Map(centres.map((c) => [c.id, c.name])),
        [centres]
    );

    // Modal state (eye button only)
    const [selectedRow, setSelectedRow] = useState<{
        studentId: string;
        cpoId: string;
        studentName: string;
        cpoName: string;
    } | null>(null);

    // Expanded rows state
    const [expandedRows, setExpandedRows] = useState<Set<string>>(new Set());

    const toggleExpand = useCallback((studentId: string, cpoId: string) => {
        const key = `${studentId}_${cpoId}`;
        setExpandedRows((prev) => {
            const next = new Set(prev);
            if (next.has(key)) {
                next.delete(key);
            } else {
                next.add(key);
            }
            return next;
        });
    }, []);

    const isExpanded = useCallback(
        (studentId: string, cpoId: string) => expandedRows.has(`${studentId}_${cpoId}`),
        [expandedRows]
    );

    // Map package_session_id → "Package Name - Level"
    const getPackageName = useCallback(
        (id: string) => {
            let details = getDetailsFromPackageSessionId({ packageSessionId: id });
            if (!details && instituteDetails?.batches_for_sessions) {
                details =
                    instituteDetails.batches_for_sessions.find(
                        (batch) => batch.package_dto?.id === id || batch.id === id
                    ) || null;
            }
            if (details) {
                const pkg = details.package_dto?.package_name || '';
                const lvl = details.level?.level_name || '';
                if (pkg && lvl) return `${pkg} - ${lvl}`;
                if (pkg) return pkg;
            }
            return id;
        },
        [getDetailsFromPackageSessionId, instituteDetails]
    );

    // Normalize paginated response (handle camel / snake)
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

    // ── Column definitions ──────────────────────────────────────────────

    const columns = useMemo<ColumnDef<StudentFeePaymentRowDTO>[]>(() => {
        const centreNameOf = (row: StudentFeePaymentRowDTO) =>
            row.sub_org_name?.trim() ||
            (row.sub_org_id ? centreNameById.get(row.sub_org_id) : undefined) ||
            '';
        const centreColumn: ColumnDef<StudentFeePaymentRowDTO> = {
            id: 'centre',
            header: centreTerm,
            accessorFn: (row) => centreNameOf(row),
            cell: ({ row }) => {
                const name = centreNameOf(row.original);
                return (
                    <div
                        className={cn(
                            'line-clamp-2 text-body',
                            name ? 'text-neutral-800' : 'text-neutral-500'
                        )}
                        title={name || undefined}
                    >
                        {name || '—'}
                    </div>
                );
            },
            size: 160,
        };
        const all: ColumnDef<StudentFeePaymentRowDTO>[] = [
            {
                id: 'expand',
                header: '',
                cell: ({ row }) => {
                    const r = row.original;
                    const expanded = isExpanded(r.student_id, r.cpo_id);
                    return (
                        <button
                            onClick={(e) => {
                                e.stopPropagation();
                                toggleExpand(r.student_id, r.cpo_id);
                            }}
                            aria-expanded={expanded}
                            aria-label={t('expandedRow.columns.installments')}
                            className="rounded-md p-1 text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-900"
                        >
                            {expanded ? (
                                <CaretDown size={14} weight="bold" />
                            ) : (
                                <CaretRight size={14} weight="bold" />
                            )}
                        </button>
                    );
                },
                size: 36,
            },
            {
                id: 'student',
                header: getTerminology(RoleTerms.Learner, SystemTerms.Learner),
                accessorFn: (row) => row.student_name || '',
                cell: ({ row }) => {
                    const r = row.original;
                    return (
                        <div className="min-w-36 space-y-0.5">
                            <div className="font-medium text-neutral-900">
                                {r.student_name || '—'}
                            </div>
                            {r.phone && (
                                <div className="text-caption text-neutral-600">{r.phone}</div>
                            )}
                        </div>
                    );
                },
                size: 150,
            },
            {
                id: 'package',
                header: t('columns.package'),
                accessorFn: (row) => {
                    const ids = row.package_session_ids || [];
                    return ids.length ? ids.map((id) => getPackageName(id)).join(', ') : '—';
                },
                cell: ({ row }) => {
                    const ids = row.original.package_session_ids || [];
                    const names = ids.map((id) => getPackageName(id));
                    const display = names.length > 0 ? names.join(', ') : '—';
                    return (
                        <div className="line-clamp-2 text-body text-neutral-800" title={display}>
                            {display}
                        </div>
                    );
                },
                size: 150,
            },
            {
                id: 'cpoName',
                header: t('columns.cpoName'),
                accessorFn: (row) => row.cpo_name || '',
                cell: ({ row }) => (
                    <div
                        className="line-clamp-2 text-body text-neutral-800"
                        title={row.original.cpo_name || undefined}
                    >
                        {row.original.cpo_name || '—'}
                    </div>
                ),
                size: 150,
            },
            {
                id: 'totalExpected',
                header: t('columns.expected'),
                accessorFn: (row) => row.total_expected_amount ?? 0,
                cell: ({ row }) => (
                    <div className="tabular-nums text-neutral-900">
                        {rupees(row.original.total_expected_amount ?? 0)}
                    </div>
                ),
                size: 90,
            },
            {
                id: 'totalPaid',
                header: t('columns.paid'),
                accessorFn: (row) => row.total_paid_amount ?? 0,
                cell: ({ row }) => (
                    <div className="tabular-nums text-neutral-900">
                        {rupees(row.original.total_paid_amount ?? 0)}
                    </div>
                ),
                size: 90,
            },
            {
                id: 'dueAmount',
                header: t('columns.due'),
                accessorFn: (row) => row.due_amount ?? 0,
                cell: ({ row }) => {
                    const due = row.original.due_amount ?? 0;
                    return (
                        <div
                            className={cn('tabular-nums', due > 0 ? 'text-neutral-900' : 'text-neutral-500')}
                        >
                            {rupees(due)}
                        </div>
                    );
                },
                size: 90,
            },
            {
                id: 'overdueAmount',
                header: t('columns.overdue'),
                accessorFn: (row) => row.overdue_amount ?? 0,
                cell: ({ row }) => {
                    const od = row.original.overdue_amount ?? 0;
                    return (
                        <div
                            className={cn(
                                'tabular-nums',
                                od > 0 ? 'font-medium text-danger-600' : 'text-neutral-500'
                            )}
                        >
                            {rupees(od)}
                        </div>
                    );
                },
                size: 80,
            },
            {
                id: 'status',
                header: t('columns.status'),
                accessorFn: (row) => row.status || '',
                cell: ({ row }) => <FeeStatusPill status={row.original.status} />,
                size: 90,
            },
            {
                id: 'progress',
                header: t('columns.progress'),
                cell: ({ row }) => {
                    const r = row.original;
                    if (isFeeTypeFiltered) {
                        return (
                            <InstallmentProgressBar
                                statuses={r.installment_statuses || []}
                            />
                        );
                    }
                    return (
                        <PercentageProgressBar
                            paid={r.total_paid_amount ?? 0}
                            due={r.due_amount ?? 0}
                            overdue={r.overdue_amount ?? 0}
                            total={r.total_expected_amount ?? 0}
                        />
                    );
                },
                size: 110,
            },
            {
                id: 'actions',
                header: '',
                cell: ({ row }) => (
                    <button
                        onClick={(e) => {
                            e.stopPropagation();
                            const r = row.original;
                            setSelectedRow({
                                studentId: r.student_id,
                                cpoId: r.cpo_id,
                                studentName: r.student_name,
                                cpoName: r.cpo_name,
                            });
                        }}
                        className="rounded-md p-1.5 text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-900"
                        title={t('actions.viewInstallments')}
                        aria-label={t('actions.viewInstallments')}
                    >
                        <Eye size={18} />
                    </button>
                ),
                size: 44,
            },
        ];
        if (!hasCentres) return all;
        // Right after the learner column.
        const at = all.findIndex((c) => c.id === 'student') + 1;
        return [...all.slice(0, at), centreColumn, ...all.slice(at)];
    }, [
        getPackageName,
        isExpanded,
        toggleExpand,
        isFeeTypeFiltered,
        t,
        hasCentres,
        centreTerm,
        centreNameById,
    ]);

    // ── Render expanded row ────────────────────────────────────────────

    const renderExpandedRow = useCallback(
        (row: StudentFeePaymentRowDTO) => {
            if (!isExpanded(row.student_id, row.cpo_id)) return null;
            return <ExpandedRowContent studentId={row.student_id} cpoId={row.cpo_id} />;
        },
        [isExpanded]
    );

    // ── Render states ───────────────────────────────────────────────────

    if (isLoading) {
        return (
            <div className="flex h-48 items-center justify-center">
                <DashboardLoader />
            </div>
        );
    }

    if (error) {
        return (
            <ErrorState
                title={t('error.title')}
                message={error instanceof Error ? error.message : t('error.genericMessage')}
            />
        );
    }

    if (!tableData) return null;

    if (tableData.content.length === 0) {
        return <EmptyState title={t('empty.title')} description={t('empty.subtitle')} />;
    }

    return (
        <>
            <div className="space-y-4">
                {/* Table Card */}
                <SectionCard
                    title={t('redesign.rosterTitle')}
                    description={t('rosterHint')}
                    flush
                >
                    <MyTable
                        data={tableData}
                        columns={columns}
                        isLoading={false}
                        error={null}
                        currentPage={currentPage}
                        scrollable={true}
                        enableColumnResizing={true}
                        enableColumnPinning={false}
                        onCellClick={(row: StudentFeePaymentRowDTO, column: ColumnDef<StudentFeePaymentRowDTO>) => {
                            const colId = column.id || (column as any).accessorKey;
                            if (colId === 'actions' || colId === 'expand') return;
                            toggleExpand(row.student_id, row.cpo_id);
                        }}
                        renderExpandedRow={renderExpandedRow}
                    />
                </SectionCard>

                <MyPagination
                    currentPage={currentPage}
                    totalPages={tableData.total_pages}
                    onPageChange={onPageChange}
                    totalElements={tableData.total_elements}
                    pageSize={tableData.page_size}
                />
            </div>

            {/* Installment Details Popup (eye button only) */}
            {selectedRow && (
                <InstallmentDetailsModal
                    open={!!selectedRow}
                    onOpenChange={(open) => {
                        if (!open) setSelectedRow(null);
                    }}
                    studentId={selectedRow.studentId}
                    cpoId={selectedRow.cpoId}
                    studentName={selectedRow.studentName}
                    cpoName={selectedRow.cpoName}
                />
            )}
        </>
    );
}
