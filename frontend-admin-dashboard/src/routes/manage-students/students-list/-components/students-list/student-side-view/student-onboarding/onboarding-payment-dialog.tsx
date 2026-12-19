/** One person's fee on a payment step: send the link, record it, change it or let them off. */
import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { Copy, SpinnerGap } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyInput } from '@/components/design-system/input';
import { Label } from '@/components/ui/label';
import { formatCurrency, formatDate } from '@/lib/formatters';
import { MarkPaidDialog } from '@/routes/manage-custom-teams/sub-orgs/-components/mark-paid-dialog';
import { completeStepInstance } from '@/routes/audience-manager/onboarding/-services/onboarding-service';
import {
    changeOnboardingPayment,
    fetchOnboardingPayment,
    onboardingPaymentKey,
    serverMessage,
    type OnboardingPayment,
} from '@/routes/audience-manager/onboarding/-services/step-types';

const TONE: Record<OnboardingPayment['status'], string> = {
    PREPARING: 'bg-neutral-100 text-neutral-600',
    DUE: 'bg-warning-50 text-warning-700',
    PAID: 'bg-success-50 text-success-700',
    WAIVED: 'bg-info-50 text-info-600',
    CANCELLED: 'bg-neutral-100 text-neutral-600',
};

export function OnboardingPaymentDialog({
    stepInstanceId,
    stepName,
    onClose,
    onChanged,
}: {
    stepInstanceId: string;
    stepName: string;
    onClose: () => void;
    onChanged: () => void;
}) {
    const { t } = useTranslation('audienceManagerOnboardingStepTypes');
    const queryClient = useQueryClient();
    const [mode, setMode] = useState<'view' | 'change' | 'waive'>('view');
    const [recording, setRecording] = useState(false);
    const [amount, setAmount] = useState('');
    const [dueDate, setDueDate] = useState('');
    const [reason, setReason] = useState('');

    const {
        data: payment,
        isLoading,
        isError,
    } = useQuery({
        queryKey: onboardingPaymentKey(stepInstanceId),
        queryFn: () => fetchOnboardingPayment(stepInstanceId),
        // The invoice is made a moment after the step is reached.
        refetchInterval: (query) => (query.state.data?.status === 'PREPARING' ? 4000 : false),
    });

    const refresh = () => {
        queryClient.invalidateQueries({ queryKey: onboardingPaymentKey(stepInstanceId) });
        onChanged();
    };
    const onError = (error: unknown) => toast.error(serverMessage(error, t('common.failed')));

    const change = useMutation({
        mutationFn: () =>
            changeOnboardingPayment(stepInstanceId, {
                amount: amount.trim(),
                due_date: dueDate || null,
            }),
        onSuccess: () => {
            toast.success(t('staffPayment.changed'));
            setMode('view');
            refresh();
        },
        onError,
    });
    const waive = useMutation({
        mutationFn: () =>
            completeStepInstance(stepInstanceId, { waive: true, reason: reason.trim() }),
        onSuccess: () => {
            toast.success(t('staffPayment.waived'));
            setMode('view');
            refresh();
        },
        onError,
    });

    const copyLink = async () => {
        try {
            await navigator.clipboard.writeText(payment?.payment_link ?? '');
            toast.success(t('staffPayment.linkCopied'));
        } catch {
            toast.error(t('common.failed'));
        }
    };

    const canWork = payment?.status === 'DUE' && payment.can_manage;
    const amountOk = /^\d+(\.\d{1,2})?$/.test(amount.trim()) && Number(amount) > 0;

    return (
        <MyDialog
            open
            onOpenChange={(o) => !o && onClose()}
            heading={stepName}
            dialogWidth="max-w-lg"
        >
            <div className="flex flex-col gap-4 p-6">
                {isLoading ? (
                    <SpinnerGap className="mx-auto size-5 animate-spin text-neutral-400" />
                ) : isError || !payment ? (
                    <p className="text-body text-danger-600">{t('common.loadFailed')}</p>
                ) : (
                    <>
                        <div className="flex items-start justify-between gap-3">
                            <div className="min-w-0">
                                <p className="text-h2 font-semibold text-neutral-900">
                                    {payment.amount !== null &&
                                        formatCurrency(payment.amount, payment.currency || 'INR')}
                                </p>
                                <p className="text-body text-neutral-600">{payment.title}</p>
                            </div>
                            <span
                                className={`shrink-0 rounded-full px-2.5 py-1 text-caption font-medium ${TONE[payment.status]}`}
                            >
                                {t(`paymentStatus.${payment.status}`)}
                            </span>
                        </div>
                        <p className="text-caption text-neutral-500">
                            {[
                                payment.status === 'DUE' &&
                                    payment.due_date &&
                                    t('staffPayment.dueOn', { date: formatDate(payment.due_date) }),
                                payment.invoice_number &&
                                    t('staffPayment.invoice', { number: payment.invoice_number }),
                                payment.waived_reason,
                            ]
                                .filter(Boolean)
                                .join(' · ')}
                        </p>
                        {payment.status === 'PREPARING' && (
                            <p className="text-caption text-neutral-500">
                                {t('staffPayment.preparing')}
                            </p>
                        )}

                        {canWork && mode === 'view' && (
                            <>
                                <div className="flex flex-wrap gap-2">
                                    <MyButton
                                        buttonType="primary"
                                        scale="medium"
                                        onClick={() => setRecording(true)}
                                    >
                                        {t('staffPayment.record')}
                                    </MyButton>
                                    {payment.payment_link && (
                                        <MyButton
                                            buttonType="secondary"
                                            scale="medium"
                                            onClick={copyLink}
                                        >
                                            <Copy size={16} /> {t('staffPayment.copyLink')}
                                        </MyButton>
                                    )}
                                </div>
                                <div className="flex gap-2 border-t border-neutral-100 pt-3">
                                    <MyButton
                                        buttonType="text"
                                        scale="small"
                                        onClick={() => {
                                            setAmount(String(payment.amount ?? ''));
                                            setDueDate(payment.due_date ?? '');
                                            setMode('change');
                                        }}
                                    >
                                        {t('staffPayment.change')}
                                    </MyButton>
                                    <MyButton
                                        buttonType="text"
                                        scale="small"
                                        onClick={() => setMode('waive')}
                                    >
                                        {t('staffPayment.waive')}
                                    </MyButton>
                                </div>
                            </>
                        )}

                        {canWork && mode === 'change' && (
                            <div className="flex flex-col gap-3 rounded-lg border border-neutral-200 p-4">
                                <div className="flex flex-col gap-3 sm:flex-row">
                                    <div className="flex flex-1 flex-col gap-1.5">
                                        <Label htmlFor="change-amount">{t('payment.amount')}</Label>
                                        <MyInput
                                            id="change-amount"
                                            inputType="text"
                                            inputMode="decimal"
                                            inputPlaceholder=""
                                            input={amount}
                                            onChangeFunction={(e) => setAmount(e.target.value)}
                                            className="sm:w-full"
                                        />
                                    </div>
                                    <div className="flex flex-1 flex-col gap-1.5">
                                        <Label htmlFor="change-date">
                                            {t('staffPayment.dueDate')}
                                        </Label>
                                        <MyInput
                                            id="change-date"
                                            inputType="date"
                                            inputPlaceholder=""
                                            input={dueDate}
                                            onChangeFunction={(e) => setDueDate(e.target.value)}
                                            className="sm:w-full"
                                        />
                                    </div>
                                </div>
                                <FormButtons
                                    onCancel={() => setMode('view')}
                                    onSave={() => change.mutate()}
                                    label={t('common.save')}
                                    disabled={!amountOk || !dueDate || change.isPending}
                                />
                            </div>
                        )}

                        {canWork && mode === 'waive' && (
                            <div className="flex flex-col gap-3 rounded-lg border border-neutral-200 p-4">
                                <Label htmlFor="waive-reason">
                                    {t('staffPayment.waiveReason')}
                                </Label>
                                <MyInput
                                    id="waive-reason"
                                    inputType="text"
                                    inputPlaceholder={t('staffPayment.waivePlaceholder')}
                                    input={reason}
                                    onChangeFunction={(e) => setReason(e.target.value)}
                                    className="sm:w-full"
                                    maxLength={500}
                                />
                                <p className="text-caption text-neutral-500">
                                    {t('staffPayment.waiveHint')}
                                </p>
                                <FormButtons
                                    onCancel={() => setMode('view')}
                                    onSave={() => waive.mutate()}
                                    label={t('staffPayment.waive')}
                                    disabled={!reason.trim() || waive.isPending}
                                />
                            </div>
                        )}
                    </>
                )}
            </div>
            {payment?.invoice_id && (
                <MarkPaidDialog
                    open={recording}
                    onOpenChange={setRecording}
                    invoiceId={payment.invoice_id}
                    invoiceNumber={payment.invoice_number ?? undefined}
                    onSuccess={refresh}
                />
            )}
        </MyDialog>
    );
}

function FormButtons({
    onCancel,
    onSave,
    label,
    disabled,
}: {
    onCancel: () => void;
    onSave: () => void;
    label: string;
    disabled: boolean;
}) {
    const { t } = useTranslation('audienceManagerOnboardingStepTypes');
    return (
        <div className="flex justify-end gap-2">
            <MyButton buttonType="secondary" scale="small" onClick={onCancel}>
                {t('common.cancel')}
            </MyButton>
            <MyButton buttonType="primary" scale="small" disable={disabled} onClick={onSave}>
                {label}
            </MyButton>
        </div>
    );
}
