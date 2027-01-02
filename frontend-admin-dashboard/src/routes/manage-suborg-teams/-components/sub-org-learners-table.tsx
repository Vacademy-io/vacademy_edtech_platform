import { useEffect, useMemo, useState } from 'react';
import { useQuery, keepPreviousData } from '@tanstack/react-query';
import type { ColumnDef } from '@tanstack/react-table';
import { useTranslation } from 'react-i18next';
import { Export, Plus } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyPagination } from '@/components/design-system/pagination';
import { MyTable, type TableData } from '@/components/design-system/table';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { fetchStudents } from '@/routes/manage-students/students-list/-services/getStudentTable';
import { ExportColumnsDialog } from '@/routes/manage-students/students-list/-components/students-list/student-list-section/export-columns-dialog';
import type { StudentFilterRequest, StudentTable } from '@/types/student-table-types';
import type { SubOrgLearnerRow } from '@/routes/manage-custom-teams/-services/custom-team-services';
import { SearchField } from '@/components/design-system/search-field';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { StatusPill } from '@/components/design-system/status-chips';
import { codeToWords } from '@/lib/formatters';

const PAGE_SIZE = 20;
const SEARCH_DELAY_MS = 300;

interface Props {
    subOrgId: string;
    instituteId: string;
    /** Finance rows for this sub-org — only used to show each learner's dues. */
    financeLearners: SubOrgLearnerRow[];
    courseLabelFor: (packageSessionId: string) => string;
    formatMoney: (value: number | null | undefined) => string;
    formatDate: (value: string | null | undefined) => string;
    /** Opens the full learner profile (same one the Students list opens). */
    onOpenLearner: (row: StudentTable) => void;
    canAddLearners: boolean;
    onAddLearners: () => void;
}

/**
 * Learners tab of a sub-org: the same table the Students list shows, scoped to this
 * sub-org. A row opens the learner profile; Export downloads every learner of the
 * sub-org with the Students-list column picker (Sub-Org and all custom fields included).
 */
export function SubOrgLearnersTable({
    subOrgId,
    instituteId,
    financeLearners,
    courseLabelFor,
    formatMoney,
    formatDate,
    onOpenLearner,
    canAddLearners,
    onAddLearners,
}: Props) {
    const { t } = useTranslation('manageSuborgTeamsSubOrgAnalyticsPanel');
    const [page, setPage] = useState(0);
    const [typed, setTyped] = useState('');
    const [name, setName] = useState('');
    const [exportOpen, setExportOpen] = useState(false);

    useEffect(() => {
        const timer = setTimeout(() => {
            setName(typed.trim());
            setPage(0);
        }, SEARCH_DELAY_MS);
        return () => clearTimeout(timer);
    }, [typed]);

    const filters = useMemo<StudentFilterRequest>(
        () => ({
            institute_ids: [instituteId],
            sub_org_ids: [subOrgId],
            ...(name ? { name } : {}),
        }),
        [instituteId, subOrgId, name]
    );

    const query = useQuery({
        queryKey: ['sub-org-learners-table', subOrgId, instituteId, name, page],
        queryFn: () => fetchStudents({ pageNo: page, pageSize: PAGE_SIZE, filters }),
        placeholderData: keepPreviousData,
        enabled: !!subOrgId && !!instituteId,
    });

    const duesByUser = useMemo(() => {
        const map = new Map<string, SubOrgLearnerRow>();
        financeLearners.forEach((l) => map.set(l.user_id, l));
        return map;
    }, [financeLearners]);

    const rows = query.data?.content ?? [];
    const total = query.data?.total_elements ?? 0;
    const tableData = useMemo<TableData<StudentTable>>(
        () => ({
            content: rows,
            total_pages: Math.max(1, query.data?.total_pages ?? 1),
            page_no: page,
            page_size: PAGE_SIZE,
            total_elements: total,
            last: query.data?.last ?? true,
        }),
        [rows, query.data, page, total]
    );

    const muted = <span className="text-caption text-muted-foreground">—</span>;

    const columns: ColumnDef<StudentTable>[] = [
        {
            id: 'name',
            header: t('learnersTab.columns.name'),
            size: 220,
            cell: ({ row }) => (
                <div className="min-w-0">
                    <p className="truncate text-body font-medium text-neutral-900">
                        {row.original.full_name || row.original.user_id}
                    </p>
                    {row.original.email && (
                        <p className="truncate text-caption text-muted-foreground">
                            {row.original.email}
                        </p>
                    )}
                </div>
            ),
        },
        {
            id: 'phone',
            header: t('learnersTab.columns.phone'),
            size: 140,
            cell: ({ row }) =>
                row.original.mobile_number ? (
                    <span className="text-caption text-foreground">
                        {row.original.mobile_number}
                    </span>
                ) : (
                    muted
                ),
        },
        {
            id: 'course',
            header: t('learnersTab.columns.course'),
            size: 240,
            cell: ({ row }) =>
                row.original.package_session_id ? (
                    <span className="line-clamp-2 text-caption text-foreground">
                        {courseLabelFor(row.original.package_session_id)}
                    </span>
                ) : (
                    muted
                ),
        },
        {
            id: 'enrolled',
            header: t('learnersTab.columns.enrolled'),
            size: 130,
            cell: ({ row }) => {
                const date =
                    row.original.enrolled_date ||
                    duesByUser.get(row.original.user_id)?.enrolled_date;
                return date ? (
                    <span className="text-caption text-foreground">{formatDate(date)}</span>
                ) : (
                    muted
                );
            },
        },
        {
            id: 'status',
            header: t('learnersTab.columns.status'),
            size: 110,
            cell: ({ row }) => (
                <StatusPill tone={row.original.status === 'ACTIVE' ? 'success' : 'neutral'}>
                    {codeToWords(row.original.status)}
                </StatusPill>
            ),
        },
        {
            id: 'dues',
            header: t('learnersTab.columns.dues'),
            size: 150,
            cell: ({ row }) => {
                const fin = duesByUser.get(row.original.user_id);
                const hasDues =
                    (fin?.pending_installments_count ?? 0) > 0 || (fin?.outstanding_amount ?? 0) > 0;
                if (!fin || !hasDues) return muted;
                return (
                    <div className="text-caption">
                        <span className="font-medium text-warning-600">
                            {formatMoney(fin.outstanding_amount)}
                        </span>
                        <span className="ms-1 text-muted-foreground">
                            {t('learnersTab.dueCount', { count: fin.pending_installments_count })}
                        </span>
                    </div>
                );
            },
        },
    ];

    return (
        <section className="flex flex-col gap-3">
            <header className="flex flex-wrap items-center justify-between gap-2">
                <h3 className="text-title text-neutral-900">
                    {t('learnersTab.heading', { count: total })}
                </h3>
                <div className="flex flex-wrap items-center gap-2">
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        disable={total === 0}
                        onClick={() => setExportOpen(true)}
                    >
                        <Export className="size-4" />
                        {t('learnersTab.export')}
                    </MyButton>
                    {canAddLearners && (
                        <MyButton
                            type="button"
                            buttonType="primary"
                            scale="small"
                            onClick={onAddLearners}
                        >
                            <Plus className="size-4" />
                            {t('learnersTab.addLearners')}
                        </MyButton>
                    )}
                </div>
            </header>

            <SearchField
                type="search"
                value={typed}
                onChange={(event) => setTyped(event.target.value)}
                placeholder={t('learnersTab.searchPlaceholder')}
            />

            {query.isLoading ? (
                <DashboardLoader />
            ) : query.isError ? (
                <ErrorState
                    title={t('learnersTab.loadFailed')}
                    onRetry={() => void query.refetch()}
                />
            ) : rows.length === 0 ? (
                <EmptyState
                    compact
                    title={name ? t('learnersTab.noMatches') : t('learnersTab.noLearners')}
                />
            ) : (
                <>
                    <MyTable<StudentTable>
                        fillContainer
                        enableColumnResizing={false}
                        data={tableData}
                        columns={columns}
                        isLoading={false}
                        error={null}
                        currentPage={page}
                        scrollable
                        onCellClick={(row) => onOpenLearner(row)}
                    />
                    <MyPagination
                        currentPage={page}
                        totalPages={tableData.total_pages}
                        totalElements={total}
                        pageSize={PAGE_SIZE}
                        onPageChange={setPage}
                        compactOnPhone
                    />
                </>
            )}

            <ExportColumnsDialog
                open={exportOpen}
                onOpenChange={setExportOpen}
                appliedFilters={{ institute_ids: [instituteId], sub_org_ids: [subOrgId] }}
                totalElements={total}
                preselectColumnIds={['sub_org_name']}
                fileNamePrefix="sub_org_learners_export"
            />
        </section>
    );
}
