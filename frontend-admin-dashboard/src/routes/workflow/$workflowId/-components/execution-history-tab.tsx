import { useState, useEffect } from 'react';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { getExecutionSummaryQuery } from '@/services/workflow-service';
import { ExecutionSummaryCards } from './execution-summary-cards';
import { ExecutionDetailDrawer } from './execution-detail-drawer';
import { CaretLeft, CaretRight } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { BASE_URL } from '@/constants/urls';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { Segmented } from '@/components/design-system/segmented';
import { Input } from '@/components/ui/input';
import { actionName } from '@/lib/action-names';
import { formatDateTime } from '@/lib/formatters';

interface ExecutionRow {
    id: string;
    idempotency_key: string;
    status: string;
    error_message: string | null;
    started_at: string | null;
    completed_at: string | null;
    created_at: string;
    updated_at: string;
    workflow_id: string;
    workflow_name: string;
    workflow_schedule_id?: string;
}

interface Props {
    workflowId: string;
    instituteId: string;
    onViewOnDiagram?: (executionId: string) => void;
}

const STATUS_FILTERS = ['ALL', 'COMPLETED', 'FAILED', 'PROCESSING', 'PENDING'] as const;

const statusBadgeColor: Record<string, string> = {
    COMPLETED: 'bg-success-50 text-success-700',
    FAILED: 'bg-danger-50 text-danger-700',
    PROCESSING: 'bg-info-50 text-info-700',
    PENDING: 'bg-warning-50 text-warning-700',
};

export function ExecutionHistoryTab({ workflowId, instituteId, onViewOnDiagram }: Props) {
    const { t } = useTranslation('workflowExecutionHistoryTab');
    const [statusFilter, setStatusFilter] = useState<string>('ALL');
    const [page, setPage] = useState(0);
    const pageSize = 10;

    // Date range: default last 7 days
    // Use date-only inputs (YYYY-MM-DD) and append UTC boundaries when sending to API
    const todayStr = new Date().toISOString().slice(0, 10); // "2026-04-20"
    const weekAgoStr = new Date(Date.now() - 7 * 86400000).toISOString().slice(0, 10); // "2026-04-13"

    const [startDate, setStartDate] = useState(weekAgoStr);
    const [endDate, setEndDate] = useState(todayStr);

    // Append UTC boundaries: start at 00:00:00Z, end at 23:59:59Z
    const startIso = startDate ? `${startDate}T00:00:00.000Z` : undefined;
    const endIso = endDate ? `${endDate}T23:59:59.999Z` : undefined;

    // Fetch execution list
    const { data: executionData, isLoading } = useQuery({
        queryKey: ['WORKFLOW_EXECUTIONS', workflowId, statusFilter, startIso, endIso, page],
        queryFn: async () => {
            const body: Record<string, unknown> = {
                institute_id: instituteId,
                workflow_ids: [workflowId],
                sort_columns: { startedAt: 'desc' },
            };
            if (statusFilter !== 'ALL') body.statuses = [statusFilter];
            if (startIso) body.start_date = startIso;
            if (endIso) body.end_date = endIso;

            const resp = await authenticatedAxiosInstance.post(
                `${BASE_URL}/admin-core-service/v1/workflow-execution/list?pageNo=${page}&pageSize=${pageSize}`,
                body
            );
            return resp.data as {
                content: ExecutionRow[];
                total_elements: number;
                total_pages: number;
                page_number: number;
            };
        },
        staleTime: 30_000,
    });

    // Fetch summary
    const { data: summary } = useQuery(
        getExecutionSummaryQuery(workflowId, startIso, endIso)
    );

    // Drawer state
    const [selectedExecution, setSelectedExecution] = useState<ExecutionRow | null>(null);
    const [drawerOpen, setDrawerOpen] = useState(false);

    // Reset page when filter changes
    useEffect(() => setPage(0), [statusFilter, startDate, endDate]);

    const executions = executionData?.content ?? [];
    const totalPages = executionData?.total_pages ?? 0;

    const statusFilterLabels: Record<(typeof STATUS_FILTERS)[number], string> = {
        ALL: t('statusFilters.all'),
        COMPLETED: t('statusFilters.completed'),
        FAILED: t('statusFilters.failed'),
        PROCESSING: t('statusFilters.processing'),
        PENDING: t('statusFilters.pending'),
    };

    return (
        <div className="space-y-4">
            {/* Summary cards */}
            {summary && <ExecutionSummaryCards summary={summary} />}

            {/* Filters row */}
            <div className="flex flex-wrap items-center gap-2">
                <Segmented
                    value={statusFilter}
                    onChange={setStatusFilter}
                    label={t('table.status')}
                    options={STATUS_FILTERS.map((s) => ({ value: s, label: statusFilterLabels[s] }))}
                />
                <div className="flex-1" />
                <Input
                    type="date"
                    value={startDate}
                    onChange={(e) => setStartDate(e.target.value)}
                    className="w-auto"
                />
                <span className="text-body text-neutral-500">{t('to')}</span>
                <Input
                    type="date"
                    value={endDate}
                    onChange={(e) => setEndDate(e.target.value)}
                    className="w-auto"
                />
            </div>

            {/* Execution table */}
            <div className="overflow-hidden rounded-xl border border-neutral-200">
                <Table>
                    <TableHeader className="bg-neutral-50">
                        <TableRow>
                            <TableHead>{t('table.started')}</TableHead>
                            <TableHead>{t('table.completed')}</TableHead>
                            <TableHead>{t('table.status')}</TableHead>
                            <TableHead>{t('table.duration')}</TableHead>
                            <TableHead>{t('table.error')}</TableHead>
                        </TableRow>
                    </TableHeader>
                    <TableBody>
                        {isLoading ? (
                            <TableRow>
                                <TableCell colSpan={5} className="py-8 text-center text-neutral-600">
                                    {t('loading')}
                                </TableCell>
                            </TableRow>
                        ) : executions.length === 0 ? (
                            <TableRow>
                                <TableCell colSpan={5} className="py-12 text-center">
                                    <div className="space-y-2">
                                        <p className="text-sm font-medium text-muted-foreground">{t('empty.title')}</p>
                                        <p className="text-xs text-neutral-500 max-w-md mx-auto">
                                            {t('empty.hint')}
                                        </p>
                                    </div>
                                </TableCell>
                            </TableRow>
                        ) : (
                            executions.map((ex) => {
                                const duration =
                                    ex.started_at && ex.completed_at
                                        ? new Date(ex.completed_at).getTime() - new Date(ex.started_at).getTime()
                                        : null;
                                return (
                                    <TableRow
                                        key={ex.id}
                                        className="cursor-pointer"
                                        onClick={() => {
                                            setSelectedExecution(ex);
                                            setDrawerOpen(true);
                                            if (onViewOnDiagram) onViewOnDiagram(ex.id);
                                        }}
                                    >
                                        <TableCell className="text-caption">
                                            {ex.started_at ? formatDateTime(ex.started_at) : '-'}
                                        </TableCell>
                                        <TableCell className="text-caption">
                                            {ex.completed_at ? formatDateTime(ex.completed_at) : '-'}
                                        </TableCell>
                                        <TableCell>
                                            <Badge className={`${statusBadgeColor[ex.status] ?? 'bg-gray-100'} text-2xs`}>
                                                {ex.status}
                                            </Badge>
                                        </TableCell>
                                        <TableCell className="text-caption">
                                            {duration !== null
                                                ? duration < 1000
                                                    ? `${duration}ms`
                                                    : `${(duration / 1000).toFixed(1)}s`
                                                : '-'}
                                        </TableCell>
                                        <TableCell className="text-caption truncate max-w-[200px]">
                                            {ex.error_message ?? ''}
                                        </TableCell>
                                    </TableRow>
                                );
                            })
                        )}
                    </TableBody>
                </Table>
            </div>

            {/* Pagination */}
            {totalPages > 1 && (
                <div className="flex items-center justify-between">
                    <span className="text-xs text-muted-foreground">
                        {t('pagination.summary', {
                            current: page + 1,
                            total: totalPages,
                            count: executionData?.total_elements ?? 0,
                        })}
                    </span>
                    <div className="flex gap-1">
                        <Button title={actionName('previous')} variant="outline" size="sm" disabled={page === 0} onClick={() => setPage(page - 1)}>
                            <CaretLeft size={14} />
                        </Button>
                        <Button title={actionName('next')}
                            variant="outline"
                            size="sm"
                            disabled={page >= totalPages - 1}
                            onClick={() => setPage(page + 1)}
                        >
                            <CaretRight size={14} />
                        </Button>
                    </div>
                </div>
            )}

            {/* Detail drawer */}
            <ExecutionDetailDrawer
                execution={selectedExecution}
                open={drawerOpen}
                onOpenChange={setDrawerOpen}
                onViewOnDiagram={onViewOnDiagram}
            />
        </div>
    );
}
