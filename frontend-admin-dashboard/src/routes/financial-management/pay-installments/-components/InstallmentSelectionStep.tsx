import { useState, useMemo, useEffect } from 'react';
import { useQuery, useMutation, useQueryClient, keepPreviousData } from '@tanstack/react-query';
import { ArrowClockwise, CaretRight, DownloadSimple, PencilSimple, Spinner } from '@phosphor-icons/react';
import dayjs from 'dayjs';
import { toast } from 'sonner';
import { useTranslation } from 'react-i18next';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { StudentFeePaymentRowDTO, StudentFeeDueDTO } from '@/types/manage-finances';
import {
    fetchStudentDues,
    getStudentDuesQueryKey,
    generateInvoiceForInstallments,
    sendInvoiceEmail,
    getReceiptUrlForInstallment,
    StudentDuesFilterRequest,
} from '@/services/manage-finances';
import { useTheme } from '@/providers/theme/theme-provider';
import { InvoiceActionDialog } from './InvoiceActionDialog';
import { AdjustmentDialog } from './AdjustmentDialog';
import { cn } from '@/lib/utils';
import { MyButton } from '@/components/design-system/button';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { MyPagination } from '@/components/design-system/pagination';
import { Segmented } from '@/components/design-system/segmented';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { StatusPill } from '@/components/design-system/status-chips';
import { Checkbox } from '@/components/ui/checkbox';
import { Input } from '@/components/ui/input';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import { codeToWords } from '@/lib/formatters';
import {
    ADJUSTMENT_TONE,
    AdjustmentAmount,
    FeeStatusPill,
    StudentLine,
    rupees,
} from './parts';

const PAGE_SIZE = 10;

/** Which instalments to list. */
const FILTERS = [
    { value: 'ALL', label: 'filters.all' },
    { value: 'OVERDUE', label: 'filters.overdue' },
    { value: 'PENDING', label: 'filters.due' },
    { value: 'PARTIAL_PAID', label: 'filters.partial' },
    { value: 'PAID', label: 'filters.paid' },
];

// ─── Component ──────────────────────────────────────────────────────────────

interface InstallmentSelectionStepProps {
    student: StudentFeePaymentRowDTO;
    onBack: () => void;
    onProceedToPayment: (selectedDues: StudentFeeDueDTO[]) => void;
}

export function InstallmentSelectionStep({
    student,
    onBack,
    onProceedToPayment,
}: InstallmentSelectionStepProps) {
    const { t } = useTranslation('financialManagementInstallmentSelectionStep');
    const { getPrimaryColorCode } = useTheme();
    const queryClient = useQueryClient();

    // Filters + pagination
    const [statusFilter, setStatusFilter] = useState('ALL');
    const [dueDateFrom, setDueDateFrom] = useState('');
    const [dueDateTo, setDueDateTo] = useState('');
    const [page, setPage] = useState(0);

    const filterBody = useMemo<StudentDuesFilterRequest>(() => ({
        status: statusFilter === 'ALL' ? undefined : statusFilter,
        start_due_date: dueDateFrom || undefined,
        end_due_date: dueDateTo || undefined,
        page,
        size: PAGE_SIZE,
    }), [statusFilter, dueDateFrom, dueDateTo, page]);

    // Reset to first page whenever filter inputs change
    useEffect(() => {
        setPage(0);
    }, [statusFilter, dueDateFrom, dueDateTo]);

    const { data: pageData, isLoading, error, refetch, isFetching } = useQuery({
        queryKey: [...getStudentDuesQueryKey(student.student_id), filterBody],
        queryFn: () => fetchStudentDues(student.student_id, filterBody),
        staleTime: 30000,
        placeholderData: keepPreviousData,
    });

    // Cross-page selection: persist full DTOs as user navigates/filters
    const [selectedDuesMap, setSelectedDuesMap] = useState<Map<string, StudentFeeDueDTO>>(new Map());
    const [showInvoiceDialog, setShowInvoiceDialog] = useState(false);
    const [isSelectingAll, setIsSelectingAll] = useState(false);

    const pageContent = pageData?.content ?? [];
    const pageSelectable = useMemo(
        () => pageContent.filter((d) => d.status !== 'PAID'),
        [pageContent]
    );
    const selectedDues = useMemo(() => Array.from(selectedDuesMap.values()), [selectedDuesMap]);
    const selectedIds = useMemo(() => new Set(selectedDuesMap.keys()), [selectedDuesMap]);

    const totalSelectedDue = useMemo(
        () => selectedDues.reduce((sum, d) => sum + d.amount_due, 0),
        [selectedDues]
    );

    const summaryTotals = {
        totalFee: pageData?.total_fee ?? 0,
        totalPaid: pageData?.total_paid ?? 0,
        totalDue: pageData?.total_due ?? 0,
    };

    const totalElements = pageData?.total_elements ?? 0;
    const totalPages = pageData?.total_pages ?? 0;

    const hasActiveFilters = statusFilter !== 'ALL' || dueDateFrom || dueDateTo;

    const clearFilters = () => {
        setStatusFilter('ALL');
        setDueDateFrom('');
        setDueDateTo('');
    };

    const toggleSelect = (id: string, due: StudentFeeDueDTO) => {
        setSelectedDuesMap((prev) => {
            const next = new Map(prev);
            if (next.has(id)) next.delete(id);
            else next.set(id, due);
            return next;
        });
    };

    const pageFullySelected =
        pageSelectable.length > 0 && pageSelectable.every((d) => selectedDuesMap.has(d.id));

    const togglePageSelection = () => {
        setSelectedDuesMap((prev) => {
            const next = new Map(prev);
            if (pageFullySelected) {
                pageSelectable.forEach((d) => next.delete(d.id));
            } else {
                pageSelectable.forEach((d) => next.set(d.id, d));
            }
            return next;
        });
    };

    const handleSelectAllFiltered = async () => {
        setIsSelectingAll(true);
        try {
            const allMatching = await fetchStudentDues(student.student_id, {
                ...filterBody,
                fetch_all: true,
            });
            setSelectedDuesMap((prev) => {
                const next = new Map(prev);
                for (const d of allMatching.content) {
                    if (d.status !== 'PAID') next.set(d.id, d);
                }
                return next;
            });
            toast.success(
                t('toast.selectedInstallments', {
                    count: allMatching.content.filter((d) => d.status !== 'PAID').length,
                })
            );
        } catch {
            toast.error(t('toast.selectAllFailed'));
        } finally {
            setIsSelectingAll(false);
        }
    };

    const clearSelection = () => setSelectedDuesMap(new Map());

    const [adjustmentDialogInstallment, setAdjustmentDialogInstallment] = useState<StudentFeeDueDTO | null>(null);
    const [downloadingReceiptId, setDownloadingReceiptId] = useState<string | null>(null);

    const handleDownloadReceipt = async (installmentId: string, e: React.MouseEvent) => {
        e.stopPropagation();
        setDownloadingReceiptId(installmentId);
        try {
            const data = await getReceiptUrlForInstallment(installmentId);
            window.open(data.download_url, '_blank');
        } catch {
            toast.error(t('toast.noReceiptFound'));
        } finally {
            setDownloadingReceiptId(null);
        }
    };

    const invoiceMutation = useMutation({
        mutationFn: () =>
            generateInvoiceForInstallments(student.student_id, Array.from(selectedIds)),
        onSuccess: (data) => {
            if (data.download_url) {
                window.open(data.download_url, '_blank');
                toast.success(t('toast.invoiceDownloaded'));
                setShowInvoiceDialog(false);
            } else {
                toast.error(t('toast.invoiceDownloadUrlMissing'));
            }
        },
        onError: (err: any) => {
            toast.error(err?.response?.data?.error || err?.message || t('toast.invoiceGenerateFailed'));
        },
    });

    const emailInvoiceMutation = useMutation({
        mutationFn: async (email: string) => {
            const data = await generateInvoiceForInstallments(
                student.student_id,
                Array.from(selectedIds)
            );
            if (!data.download_url) throw new Error(t('toast.invoiceDownloadUrlMissing'));
            await sendInvoiceEmail(email, student.student_name, data.download_url, getPrimaryColorCode());
        },
        onSuccess: () => {
            toast.success(t('toast.invoiceEmailed'));
            setShowInvoiceDialog(false);
        },
        onError: (err: any) => {
            toast.error(err?.response?.data?.error || err?.message || t('toast.invoiceEmailFailed'));
        },
    });

    // ── Render ───────────────────────────────────────────────────────────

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
                title={t('errors.unableToLoad')}
                message={error instanceof Error ? error.message : t('errors.tryAgain')}
                onRetry={() => void refetch()}
                retrying={isFetching}
            />
        );
    }

    return (
        <div className="flex min-h-0 flex-1 flex-col gap-4">
            <StudentLine
                name={student.student_name}
                phone={student.phone}
                backLabel={t('changeStudent')}
                onBack={onBack}
            />

            {totalElements === 0 && !hasActiveFilters ? (
                <EmptyState
                    title={t('emptyState.noDues')}
                    description={t('emptyState.noPendingInstallments')}
                />
            ) : (
                <>
                    <StatStrip columns={3} compact>
                        <Stat
                            label={t('summaryCards.totalFee')}
                            value={rupees(summaryTotals.totalFee)}
                        />
                        <Stat
                            label={t('summaryCards.paid')}
                            value={rupees(summaryTotals.totalPaid)}
                        />
                        <Stat
                            label={t('summaryCards.due')}
                            value={rupees(summaryTotals.totalDue)}
                        />
                    </StatStrip>

                    <div className="flex flex-wrap items-center gap-x-3 gap-y-2">
                        <Segmented
                            label={t('table.status')}
                            options={FILTERS.map((f) => ({ value: f.value, label: t(f.label) }))}
                            value={statusFilter}
                            onChange={setStatusFilter}
                        />
                        <label className="flex items-center gap-2 text-caption text-neutral-600">
                            {t('filters.from')}
                            <Input
                                type="date"
                                value={dueDateFrom}
                                onChange={(e) => setDueDateFrom(e.target.value)}
                                className="w-36"
                            />
                        </label>
                        <label className="flex items-center gap-2 text-caption text-neutral-600">
                            {t('filters.to')}
                            <Input
                                type="date"
                                value={dueDateTo}
                                onChange={(e) => setDueDateTo(e.target.value)}
                                className="w-36"
                            />
                        </label>
                        {hasActiveFilters && (
                            <MyButton
                                type="button"
                                buttonType="text"
                                scale="small"
                                onClick={clearFilters}
                            >
                                {t('filters.clear')}
                            </MyButton>
                        )}
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            layoutVariant="icon"
                            className="ms-auto"
                            title={t('refresh')}
                            aria-label={t('refresh')}
                            onClick={() => void refetch()}
                            disable={isFetching}
                        >
                            <ArrowClockwise size={16} className={cn(isFetching && 'animate-spin')} />
                        </MyButton>
                    </div>

                    {pageFullySelected && totalElements > pageContent.length && (
                        <div className="flex flex-wrap items-center gap-x-3 gap-y-1 rounded-lg bg-neutral-100 px-3 py-2 text-body text-neutral-700">
                            {t('selectAllBanner.allSelectedOnPage', {
                                count: pageSelectable.length,
                            })}
                            <button
                                type="button"
                                onClick={handleSelectAllFiltered}
                                disabled={isSelectingAll}
                                className="font-medium text-primary-700 underline-offset-4 hover:underline disabled:opacity-50"
                            >
                                {isSelectingAll
                                    ? t('selectAllBanner.selecting')
                                    : t('selectAllBanner.selectAllFiltered', {
                                          count: totalElements,
                                      })}
                            </button>
                        </div>
                    )}

                    <div className="overflow-hidden rounded-xl border border-neutral-200">
                        <Table className="min-w-max">
                            <TableHeader>
                                <TableRow>
                                    <TableHead className="w-10">
                                        <Checkbox
                                            checked={pageFullySelected}
                                            onCheckedChange={togglePageSelection}
                                            disabled={pageSelectable.length === 0}
                                            aria-label={t('selectPage')}
                                        />
                                    </TableHead>
                                    <TableHead>{t('table.feeType')}</TableHead>
                                    <TableHead>{t('table.cpoPlan')}</TableHead>
                                    <TableHead className="text-end">{t('table.expected')}</TableHead>
                                    <TableHead className="text-end">
                                        {t('table.adjustment')}
                                    </TableHead>
                                    <TableHead className="text-end">{t('table.paid')}</TableHead>
                                    <TableHead className="text-end">{t('table.due')}</TableHead>
                                    <TableHead>{t('table.dueDate')}</TableHead>
                                    <TableHead>{t('table.status')}</TableHead>
                                    <TableHead className="w-10" />
                                </TableRow>
                            </TableHeader>
                            <TableBody>
                                {pageContent.length === 0 && (
                                    <TableRow>
                                        <TableCell
                                            colSpan={10}
                                            className="py-10 text-center text-neutral-600"
                                        >
                                            {t('table.noResults')}
                                        </TableCell>
                                    </TableRow>
                                )}
                                {pageContent.map((inst: StudentFeeDueDTO) => {
                                    const isSelectable = inst.status !== 'PAID';
                                    const isSelected = selectedDuesMap.has(inst.id);
                                    return (
                                        <TableRow
                                            key={inst.id}
                                            data-state={isSelected ? 'selected' : undefined}
                                            className={cn(isSelectable && 'cursor-pointer')}
                                            onClick={() =>
                                                isSelectable && toggleSelect(inst.id, inst)
                                            }
                                        >
                                            <TableCell>
                                                <Checkbox
                                                    checked={isSelected}
                                                    disabled={!isSelectable}
                                                    onCheckedChange={() =>
                                                        toggleSelect(inst.id, inst)
                                                    }
                                                    onClick={(e) => e.stopPropagation()}
                                                    aria-label={inst.fee_type_name}
                                                />
                                            </TableCell>
                                            <TableCell className="font-medium text-neutral-900">
                                                {inst.fee_type_name}
                                            </TableCell>
                                            <TableCell>{inst.cpo_name || '\u2014'}</TableCell>
                                            <TableCell className="text-end tabular-nums">
                                                {rupees(inst.amount_expected)}
                                            </TableCell>
                                            <TableCell className="text-end">
                                                <div className="flex items-center justify-end gap-2">
                                                    {inst.adjustment_status ? (
                                                        <div className="flex flex-col items-end gap-1">
                                                            <AdjustmentAmount
                                                                type={inst.adjustment_type}
                                                                amount={inst.adjustment_amount}
                                                            />
                                                            <StatusPill
                                                                tone={
                                                                    ADJUSTMENT_TONE[
                                                                        inst.adjustment_status
                                                                    ] ?? 'neutral'
                                                                }
                                                            >
                                                                {inst.adjustment_status ===
                                                                'PENDING_FOR_APPROVAL'
                                                                    ? t('adjustment.pending')
                                                                    : codeToWords(
                                                                          inst.adjustment_status
                                                                      )}
                                                            </StatusPill>
                                                        </div>
                                                    ) : (
                                                        <span className="text-neutral-500">
                                                            {'\u2014'}
                                                        </span>
                                                    )}
                                                    {isSelectable && (
                                                        <button
                                                            type="button"
                                                            title={t('adjustment.adjustTooltip')}
                                                            aria-label={t(
                                                                'adjustment.adjustTooltip'
                                                            )}
                                                            onClick={(e) => {
                                                                e.stopPropagation();
                                                                setAdjustmentDialogInstallment(inst);
                                                            }}
                                                            className="flex size-7 items-center justify-center rounded-md text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-900"
                                                        >
                                                            <PencilSimple size={16} />
                                                        </button>
                                                    )}
                                                </div>
                                            </TableCell>
                                            <TableCell className="text-end tabular-nums">
                                                {rupees(inst.amount_paid)}
                                            </TableCell>
                                            <TableCell className="text-end font-medium tabular-nums text-neutral-900">
                                                {inst.amount_due > 0
                                                    ? rupees(inst.amount_due)
                                                    : '\u2014'}
                                            </TableCell>
                                            <TableCell>
                                                {inst.due_date
                                                    ? dayjs(inst.due_date).format('D MMM YYYY')
                                                    : '\u2014'}
                                                {inst.is_overdue && (
                                                    <span className="block text-caption text-danger-600">
                                                        {t('status.overdue')}
                                                        {inst.days_overdue > 0 &&
                                                            ` ${t('status.daysOverdue', {
                                                                count: inst.days_overdue,
                                                            })}`}
                                                    </span>
                                                )}
                                            </TableCell>
                                            <TableCell>
                                                <FeeStatusPill status={inst.status} />
                                            </TableCell>
                                            <TableCell>
                                                {inst.status === 'PAID' && (
                                                    <button
                                                        type="button"
                                                        title={t('downloadReceiptTooltip')}
                                                        aria-label={t('downloadReceiptTooltip')}
                                                        onClick={(e) =>
                                                            handleDownloadReceipt(inst.id, e)
                                                        }
                                                        disabled={downloadingReceiptId === inst.id}
                                                        className="flex size-7 items-center justify-center rounded-md text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-900 disabled:opacity-50"
                                                    >
                                                        {downloadingReceiptId === inst.id ? (
                                                            <Spinner
                                                                size={16}
                                                                className="animate-spin"
                                                            />
                                                        ) : (
                                                            <DownloadSimple size={16} />
                                                        )}
                                                    </button>
                                                )}
                                            </TableCell>
                                        </TableRow>
                                    );
                                })}
                            </TableBody>
                        </Table>
                    </div>

                    <MyPagination
                        currentPage={page}
                        totalPages={totalPages}
                        onPageChange={setPage}
                        totalElements={totalElements}
                        pageSize={PAGE_SIZE}
                    />

                    <div
                        data-assistant-fab="avoid-phone"
                        className="sticky bottom-0 z-10 mt-auto flex flex-wrap items-center gap-3 rounded-xl border border-neutral-200 bg-white px-4 py-3 shadow-md"
                    >
                        <p className="min-w-0 flex-1 text-body text-neutral-700">
                            <span className="font-semibold tabular-nums text-neutral-900">
                                {selectedDuesMap.size}
                            </span>{' '}
                            {t('bottomBar.installmentsSelected', { count: selectedDuesMap.size })}
                            {selectedDuesMap.size > 0 && (
                                <>
                                    {' \u00b7 '}
                                    {t('bottomBar.totalDue')}{' '}
                                    <span className="font-semibold tabular-nums text-neutral-900">
                                        {rupees(totalSelectedDue)}
                                    </span>
                                    {' \u00b7 '}
                                    <button
                                        type="button"
                                        onClick={clearSelection}
                                        className="font-medium text-primary-700 underline-offset-4 hover:underline"
                                    >
                                        {t('filters.clear')}
                                    </button>
                                </>
                            )}
                        </p>
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => setShowInvoiceDialog(true)}
                            disable={selectedDuesMap.size === 0}
                        >
                            {t('bottomBar.generateInvoice')}
                        </MyButton>
                        <MyButton
                            type="button"
                            buttonType="primary"
                            scale="medium"
                            onClick={() => onProceedToPayment(selectedDues)}
                            disable={selectedDuesMap.size === 0}
                        >
                            {t('bottomBar.proceedToPay')}
                            <CaretRight size={16} className="rtl:-scale-x-100" />
                        </MyButton>
                    </div>
                </>
            )}

            <InvoiceActionDialog
                open={showInvoiceDialog}
                onOpenChange={setShowInvoiceDialog}
                studentName={student.student_name}
                studentEmail={student.email}
                isGenerating={invoiceMutation.isPending}
                isSendingEmail={emailInvoiceMutation.isPending}
                onDownload={() => invoiceMutation.mutate()}
                onSendEmail={(email) => emailInvoiceMutation.mutate(email)}
            />

            {adjustmentDialogInstallment && (
                <AdjustmentDialog
                    open={!!adjustmentDialogInstallment}
                    onOpenChange={(open) => {
                        if (!open) setAdjustmentDialogInstallment(null);
                    }}
                    installment={adjustmentDialogInstallment}
                    studentId={student.student_id}
                />
            )}
        </div>
    );
}
