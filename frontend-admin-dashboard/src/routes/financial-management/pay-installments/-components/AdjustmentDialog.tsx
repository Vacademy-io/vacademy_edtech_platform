import { useState } from 'react';
import { useMutation, useQuery, useQueryClient, keepPreviousData } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import dayjs from 'dayjs';
import { CaretDown, CaretLeft, CaretRight } from '@phosphor-icons/react';
import {
    Dialog,
    DialogContent,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { StudentFeeDueDTO, AdjustmentHistoryDTO } from '@/types/manage-finances';
import {
    submitAdjustment,
    retractAdjustment,
    getStudentDuesQueryKey,
    fetchAdjustmentHistory,
    getAdjustmentHistoryQueryKey,
} from '@/services/manage-finances';
import { cn } from '@/lib/utils';
import { codeToWords } from '@/lib/formatters';
import { MyButton } from '@/components/design-system/button';
import { ChoiceCard } from '@/components/design-system/choice-card';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { ADJUSTMENT_TONE, Fact, Facts, rupees } from './parts';

interface AdjustmentDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    installment: StudentFeeDueDTO;
    studentId: string;
}

const EVENT_TONE: Record<string, StatusTone> = {
    SUBMITTED: 'neutral',
    APPROVED: 'success',
    REJECTED: 'danger',
    RETRACTED: 'neutral',
};

export function AdjustmentDialog({
    open,
    onOpenChange,
    installment,
    studentId,
}: AdjustmentDialogProps) {
    const { t } = useTranslation('financialManagementAdjustmentDialog');
    const queryClient = useQueryClient();
    const [selectedType, setSelectedType] = useState<'CONCESSION' | 'PENALTY' | null>(null);
    const [amount, setAmount] = useState('');
    const [reason, setReason] = useState('');

    const hasExistingAdjustment =
        installment.adjustment_status !== null && installment.adjustment_status !== undefined;

    // ── Adjustment history (paginated, 20 per page) ─────────────────────────
    const [historyOpen, setHistoryOpen] = useState(false);
    const [historyPage, setHistoryPage] = useState(0);
    const HISTORY_SIZE = 20;

    const { data: historyData, isLoading: isHistoryLoading } = useQuery({
        queryKey: getAdjustmentHistoryQueryKey(installment.id, historyPage, HISTORY_SIZE),
        queryFn: () => fetchAdjustmentHistory(installment.id, historyPage, HISTORY_SIZE),
        enabled: open && historyOpen,
        staleTime: 10000,
        placeholderData: keepPreviousData,
    });

    const submitMutation = useMutation({
        mutationFn: () =>
            submitAdjustment({
                student_fee_payment_id: installment.id,
                user_id: studentId,
                adjustment_amount: Number(amount),
                adjustment_type: selectedType!,
                adjustment_reason: reason || undefined,
            }),
        onSuccess: () => {
            const msg =
                selectedType === 'PENALTY'
                    ? t('toast.penaltyApplied')
                    : t('toast.concessionSubmitted');
            toast.success(msg);
            queryClient.invalidateQueries({ queryKey: getStudentDuesQueryKey(studentId) });
            handleClose();
        },
        onError: (err: any) => {
            toast.error(
                err?.response?.data?.ex || err?.message || t('toast.submitFailed')
            );
        },
    });

    const retractMutation = useMutation({
        mutationFn: () =>
            retractAdjustment({ student_fee_payment_id: installment.id }),
        onSuccess: () => {
            toast.success(t('toast.retracted'));
            queryClient.invalidateQueries({ queryKey: getStudentDuesQueryKey(studentId) });
            handleClose();
        },
        onError: (err: any) => {
            toast.error(
                err?.response?.data?.ex || err?.message || t('toast.retractFailed')
            );
        },
    });

    const handleClose = () => {
        setSelectedType(null);
        setAmount('');
        setReason('');
        onOpenChange(false);
    };

    const handleSubmit = () => {
        const amt = Number(amount);
        if (!selectedType) {
            toast.error(t('toast.selectType'));
            return;
        }
        if (!amount || isNaN(amt) || amt <= 0) {
            toast.error(t('toast.invalidAmount'));
            return;
        }
        if (selectedType === 'CONCESSION' && amt > installment.amount_expected) {
            toast.error(t('toast.exceedsExpected'));
            return;
        }
        submitMutation.mutate();
    };

    const isPending = submitMutation.isPending || retractMutation.isPending;

    const typeName = (type: string | null | undefined) =>
        t(type === 'PENALTY' ? 'type.penalty' : 'type.concession');

    return (
        <Dialog open={open} onOpenChange={onOpenChange}>
            <DialogContent
                className="max-h-dialog-tall w-dialog-md gap-5 overflow-y-auto"
                onClick={(e) => e.stopPropagation()}
            >
                <DialogHeader>
                    <DialogTitle>{t('title')}</DialogTitle>
                </DialogHeader>

                <Facts>
                    <Fact label={t('summary.feeType')}>{installment.fee_type_name}</Fact>
                    <Fact label={t('summary.expected')}>{rupees(installment.amount_expected)}</Fact>
                    <Fact label={t('summary.paid')}>{rupees(installment.amount_paid)}</Fact>
                    <Fact label={t('summary.due')}>{rupees(installment.amount_due)}</Fact>
                </Facts>

                {hasExistingAdjustment && (
                    <div className="space-y-3 rounded-lg border border-neutral-200 p-4">
                        <div className="flex items-center justify-between gap-3">
                            <h3 className="text-body font-semibold text-neutral-900">
                                {t('current.heading')}
                            </h3>
                            <StatusPill
                                tone={
                                    ADJUSTMENT_TONE[installment.adjustment_status ?? ''] ?? 'neutral'
                                }
                            >
                                {codeToWords(installment.adjustment_status)}
                            </StatusPill>
                        </div>
                        <p className="text-body text-neutral-800">
                            {typeName(installment.adjustment_type)}{' '}
                            <span className="font-medium tabular-nums">
                                {rupees(installment.adjustment_amount)}
                            </span>
                        </p>
                        {installment.adjustment_reason && (
                            <p className="text-body text-neutral-600">
                                {t('reasonPrefix', { reason: installment.adjustment_reason })}
                            </p>
                        )}
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => retractMutation.mutate()}
                            disable={isPending}
                        >
                            {t('actions.retract')}
                        </MyButton>
                    </div>
                )}

                {!hasExistingAdjustment && (
                    <div className="space-y-4">
                        <div className="grid gap-3 sm:grid-cols-2">
                            <ChoiceCard
                                title={t('type.concession')}
                                description={`${t('form.concessionHint')} · ${t('form.concessionApproval')}`}
                                selected={selectedType === 'CONCESSION'}
                                onSelect={() => setSelectedType('CONCESSION')}
                            />
                            <ChoiceCard
                                title={t('type.penalty')}
                                description={`${t('form.penaltyHint')} · ${t('form.penaltyInstant')}`}
                                selected={selectedType === 'PENALTY'}
                                onSelect={() => setSelectedType('PENALTY')}
                            />
                        </div>

                        {selectedType && (
                            <>
                                <div className="space-y-1.5">
                                    <Label htmlFor="adjustment-amount">
                                        {t('form.amountLabel')}
                                    </Label>
                                    <Input
                                        id="adjustment-amount"
                                        type="number"
                                        inputMode="decimal"
                                        min={0}
                                        step={1}
                                        value={amount}
                                        onChange={(e) => setAmount(e.target.value)}
                                        placeholder={t('form.amountPlaceholder')}
                                    />
                                </div>
                                <div className="space-y-1.5">
                                    <Label htmlFor="adjustment-reason">
                                        {t('form.reasonLabel')}
                                    </Label>
                                    <Input
                                        id="adjustment-reason"
                                        value={reason}
                                        onChange={(e) => setReason(e.target.value)}
                                        placeholder={
                                            selectedType === 'CONCESSION'
                                                ? t('form.reasonPlaceholderConcession')
                                                : t('form.reasonPlaceholderPenalty')
                                        }
                                    />
                                </div>
                                <div className="flex justify-end">
                                    <MyButton
                                        type="button"
                                        buttonType="primary"
                                        scale="medium"
                                        onClick={handleSubmit}
                                        disable={isPending}
                                    >
                                        {isPending
                                            ? t('actions.submitting')
                                            : selectedType === 'PENALTY'
                                              ? t('actions.submitPenalty')
                                              : t('actions.submitConcession')}
                                    </MyButton>
                                </div>
                            </>
                        )}
                    </div>
                )}

                <div className="border-t border-neutral-200 pt-3">
                    <button
                        type="button"
                        aria-expanded={historyOpen}
                        onClick={() => setHistoryOpen((v) => !v)}
                        className="flex w-full items-center justify-between rounded-md py-1 text-body font-semibold text-neutral-900"
                    >
                        {t('history.heading')}
                        <CaretDown
                            size={16}
                            className={cn(
                                'text-neutral-500 transition-transform',
                                historyOpen && 'rotate-180'
                            )}
                        />
                    </button>
                    {historyOpen && (
                        <div className="mt-2">
                            {isHistoryLoading && !historyData && (
                                <p className="py-4 text-body text-neutral-600">
                                    {t('history.loading')}
                                </p>
                            )}
                            {historyData && historyData.content.length === 0 && (
                                <p className="py-4 text-body text-neutral-600">
                                    {t('history.empty')}
                                </p>
                            )}
                            {historyData && historyData.content.length > 0 && (
                                <>
                                    <ul className="max-h-64 divide-y divide-neutral-100 overflow-y-auto">
                                        {historyData.content.map((evt: AdjustmentHistoryDTO) => (
                                            <li key={evt.id} className="space-y-1 py-2.5">
                                                <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
                                                    <span className="text-body text-neutral-900">
                                                        {typeName(evt.adjustment_type)}{' '}
                                                        <span className="font-medium tabular-nums">
                                                            {rupees(evt.amount)}
                                                        </span>
                                                    </span>
                                                    <StatusPill
                                                        tone={
                                                            EVENT_TONE[evt.event_type] ?? 'neutral'
                                                        }
                                                    >
                                                        {codeToWords(evt.event_type)}
                                                    </StatusPill>
                                                </div>
                                                <p className="text-caption text-neutral-600">
                                                    {dayjs(evt.created_at).format(
                                                        'D MMM YYYY, h:mm A'
                                                    )}
                                                    {' · '}
                                                    {t('history.by', {
                                                        actor: evt.actor_name || evt.actor_user_id,
                                                    })}
                                                </p>
                                                {evt.reason && (
                                                    <p className="text-caption text-neutral-600">
                                                        {t('reasonPrefix', { reason: evt.reason })}
                                                    </p>
                                                )}
                                            </li>
                                        ))}
                                    </ul>
                                    {(historyData.total_pages ?? historyData.totalPages ?? 1) >
                                        1 && (
                                        <div className="flex items-center justify-between pt-2 text-caption text-neutral-600">
                                            {t('history.page', {
                                                current: historyPage + 1,
                                                total:
                                                    historyData.total_pages ??
                                                    historyData.totalPages,
                                            })}
                                            <div className="flex items-center gap-1">
                                                <MyButton
                                                    type="button"
                                                    buttonType="secondary"
                                                    scale="small"
                                                    layoutVariant="icon"
                                                    aria-label={t('history.newer')}
                                                    onClick={() =>
                                                        setHistoryPage((p) => Math.max(0, p - 1))
                                                    }
                                                    disable={historyPage === 0}
                                                >
                                                    <CaretLeft
                                                        size={14}
                                                        className="rtl:-scale-x-100"
                                                    />
                                                </MyButton>
                                                <MyButton
                                                    type="button"
                                                    buttonType="secondary"
                                                    scale="small"
                                                    layoutVariant="icon"
                                                    aria-label={t('history.older')}
                                                    onClick={() => setHistoryPage((p) => p + 1)}
                                                    disable={historyData.last}
                                                >
                                                    <CaretRight
                                                        size={14}
                                                        className="rtl:-scale-x-100"
                                                    />
                                                </MyButton>
                                            </div>
                                        </div>
                                    )}
                                </>
                            )}
                        </div>
                    )}
                </div>
            </DialogContent>
        </Dialog>
    );
}
