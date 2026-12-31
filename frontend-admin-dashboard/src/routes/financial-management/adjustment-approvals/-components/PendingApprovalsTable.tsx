import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { AdjustmentsSummary } from './AdjustmentsSummary';
import { toast } from 'sonner';
import dayjs from 'dayjs';
import { useTranslation } from 'react-i18next';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import {
    fetchPendingAdjustments,
    getPendingAdjustmentsQueryKey,
    reviewAdjustment,
} from '@/services/manage-finances';
import { StudentFeeDueDTO } from '@/types/manage-finances';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { StatusPill } from '@/components/design-system/status-chips';
import { MyButton } from '@/components/design-system/button';
import { rupees } from '@/routes/financial-management/pay-installments/-components/parts';

export function PendingApprovalsTable() {
    const { t } = useTranslation('financialManagementPendingApprovalsTable');
    const queryClient = useQueryClient();

    const { data: pending, isLoading, error } = useQuery({
        queryKey: getPendingAdjustmentsQueryKey(),
        queryFn: fetchPendingAdjustments,
        refetchInterval: 30000,
    });

    const reviewMutation = useMutation({
        mutationFn: (params: { id: string; action: 'APPROVED' | 'REJECTED' }) =>
            reviewAdjustment({
                student_fee_payment_id: params.id,
                action: params.action,
            }),
        onSuccess: (_data, variables) => {
            toast.success(
                variables.action === 'APPROVED' ? t('toast.approved') : t('toast.rejected')
            );
            queryClient.invalidateQueries({ queryKey: getPendingAdjustmentsQueryKey() });
        },
        onError: (err: any) => {
            toast.error(err?.response?.data?.ex || err?.message || t('toast.reviewFailed'));
        },
    });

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
            />
        );
    }

    if (!pending || pending.length === 0) {
        return (
            <EmptyState
                title={t('empty.noPendingApprovals')}
                description={t('empty.allReviewed')}
            />
        );
    }

    return (
        <div className="space-y-4">
            <AdjustmentsSummary items={pending} />
        <div className="overflow-hidden rounded-xl border border-neutral-200">
            <Table className="min-w-[800px]">
                    <TableHeader>
                        <TableRow className="hover:bg-transparent">
                            <TableHead>
                                {t('table.student')}
                            </TableHead>
                            <TableHead>
                                {t('table.feeType')}
                            </TableHead>
                            <TableHead>
                                {t('table.cpoPlan')}
                            </TableHead>
                            <TableHead>
                                {t('table.type')}
                            </TableHead>
                            <TableHead className="text-end">
                                {t('table.expected')}
                            </TableHead>
                            <TableHead className="text-end">
                                {t('table.amount')}
                            </TableHead>
                            <TableHead>
                                {t('table.reason')}
                            </TableHead>
                            <TableHead>
                                {t('table.dueDate')}
                            </TableHead>
                            <TableHead>
                                {t('table.actions')}
                            </TableHead>
                        </TableRow>
                    </TableHeader>
                    <TableBody>
                        {pending.map((item: StudentFeeDueDTO) => {
                            const isPenalty = item.adjustment_type === 'PENALTY';
                            return (
                                <TableRow
                                    key={item.id}
                                >
                                    <TableCell className="font-medium text-neutral-900">
                                        {item.student_name || item.user_id}
                                    </TableCell>
                                    <TableCell>
                                        {item.fee_type_name}
                                    </TableCell>
                                    <TableCell>
                                        {item.cpo_name || '\u2014'}
                                    </TableCell>
                                    <TableCell>
                                        <StatusPill tone={isPenalty ? 'danger' : 'success'} dot={false}>
                                            {isPenalty ? t('adjustmentType.penalty') : t('adjustmentType.concession')}
                                        </StatusPill>
                                    </TableCell>
                                    <TableCell className="text-end tabular-nums">
                                        {rupees(item.amount_expected)}
                                    </TableCell>
                                    <TableCell className="text-end font-medium tabular-nums">
                                        {isPenalty ? '+' : '-'}
                                        {rupees(item.adjustment_amount)}
                                    </TableCell>
                                    <TableCell
                                        className="max-w-52 truncate"
                                        title={item.adjustment_reason ?? ''}
                                    >
                                        {item.adjustment_reason || '\u2014'}
                                    </TableCell>
                                    <TableCell>
                                        {item.due_date
                                            ? dayjs(item.due_date).format('D MMM YYYY')
                                            : '\u2014'}
                                    </TableCell>
                                    <TableCell>
                                        <div className="flex items-center gap-2">
                                            <MyButton
                                                buttonType="secondary"
                                                scale="small"
                                                disable={reviewMutation.isPending}
                                                onClick={() =>
                                                    reviewMutation.mutate({
                                                        id: item.id,
                                                        action: 'APPROVED',
                                                    })
                                                }
                                            >
                                                {t('actions.approve')}
                                            </MyButton>
                                            <MyButton
                                                buttonType="text"
                                                scale="small"
                                                disable={reviewMutation.isPending}
                                                className="text-danger-600"
                                                onClick={() =>
                                                    reviewMutation.mutate({
                                                        id: item.id,
                                                        action: 'REJECTED',
                                                    })
                                                }
                                            >
                                                {t('actions.reject')}
                                            </MyButton>
                                        </div>
                                    </TableCell>
                                </TableRow>
                            );
                        })}
                    </TableBody>
                </Table>
        </div>
        </div>
    );
}
