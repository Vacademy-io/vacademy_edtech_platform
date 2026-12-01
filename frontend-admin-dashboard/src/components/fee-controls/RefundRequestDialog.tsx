/**
 * Asks for a refund on a recorded payment. Nothing moves yet: the request waits for an
 * approver, and the bills are reopened only when the refund is marked as paid out.
 */
import { useEffect, useMemo } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { Info } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyInput } from '@/components/design-system/input';
import { Alert, AlertDescription } from '@/components/ui/alert';
import {
    Form,
    FormControl,
    FormDescription,
    FormField,
    FormItem,
    FormLabel,
    FormMessage,
} from '@/components/ui/form';
import { Skeleton } from '@/components/ui/skeleton';
import { Textarea } from '@/components/ui/textarea';
import {
    PAYMENT_STANDING_QUERY_KEY,
    PENDING_APPROVALS_QUERY_KEY,
    REFUNDS_QUERY_KEY,
    describeRefundablePayment,
    refundAmountError,
    refundableAmount,
    requestRefund,
    type RefundablePayment,
} from '@/services/fee-controls';
import {
    FEE_CONTROLS_NS,
    LoadFailed,
    dayText,
    instantDayText,
    money,
    refusalText,
    useFeeRefusalToast,
} from './parts';
import { RefundStatusChip } from './RefundStatusChip';

export interface RefundTarget {
    paymentLogId: string;
    amount?: number | null;
    currency?: string | null;
}

interface RefundRequestDialogProps {
    instituteId: string;
    target: RefundTarget | null;
    onClose: () => void;
    onRequested?: () => void;
}

export function RefundRequestDialog({
    instituteId,
    target,
    onClose,
    onRequested,
}: RefundRequestDialogProps) {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    return (
        <MyDialog
            open={target !== null}
            onOpenChange={(next) => {
                if (!next) onClose();
            }}
            heading={t('refundRequest.title')}
            dialogWidth="max-w-xl"
        >
            {target && (
                <RefundRequestBody
                    key={target.paymentLogId}
                    instituteId={instituteId}
                    target={target}
                    onClose={onClose}
                    onRequested={onRequested}
                />
            )}
        </MyDialog>
    );
}

interface RefundFormValues {
    amount: string;
    reason: string;
}

function RefundRequestBody({
    instituteId,
    target,
    onClose,
    onRequested,
}: {
    instituteId: string;
    target: RefundTarget;
    onClose: () => void;
    onRequested?: () => void;
}) {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    const queryClient = useQueryClient();
    const showRefusal = useFeeRefusalToast();

    const query = useQuery({
        queryKey: [REFUNDS_QUERY_KEY, 'payment', instituteId, target.paymentLogId],
        queryFn: () => describeRefundablePayment(instituteId, target.paymentLogId),
        staleTime: 0,
        gcTime: 0,
        retry: false,
    });
    const payment: RefundablePayment | undefined = query.data;
    const currency = payment?.currency || target.currency;
    const refundable = refundableAmount(payment);

    const schema = useMemo(
        () =>
            z.object({
                amount: z.string().superRefine((value, ctx) => {
                    const problem = refundAmountError(value, refundable);
                    if (problem) {
                        ctx.addIssue({
                            code: z.ZodIssueCode.custom,
                            message: t(`refundRequest.errors.${problem}`, {
                                amount: money(refundable, currency),
                            }),
                        });
                    }
                }),
                reason: z
                    .string()
                    .trim()
                    .min(1, t('refundRequest.errors.reasonRequired'))
                    .max(2000, t('refundRequest.errors.reasonTooLong')),
            }),
        [t, refundable, currency]
    );

    const form = useForm<RefundFormValues>({
        resolver: zodResolver(schema),
        defaultValues: { amount: '', reason: '' },
        mode: 'onBlur',
    });

    // Offer the whole of what can still go back; the admin lowers it for a part refund.
    useEffect(() => {
        if (payment && refundable > 0 && !form.formState.isDirty) {
            form.reset({ amount: String(refundable), reason: '' });
        }
        // Runs once per loaded payment; the form itself is stable.
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [payment?.payment_log_id, refundable]);

    const submit = form.handleSubmit(async (values) => {
        try {
            await requestRefund({
                instituteId,
                paymentLogId: target.paymentLogId,
                amount: Number(values.amount.trim()),
                reason: values.reason,
            });
            await Promise.all([
                queryClient.invalidateQueries({ queryKey: [REFUNDS_QUERY_KEY] }),
                queryClient.invalidateQueries({ queryKey: [PENDING_APPROVALS_QUERY_KEY] }),
                queryClient.invalidateQueries({ queryKey: [PAYMENT_STANDING_QUERY_KEY] }),
            ]);
            toast.success(t('refundRequest.requested'));
            onRequested?.();
            onClose();
        } catch (error) {
            showRefusal(error, t('refundRequest.failed'));
        }
    });

    if (query.isPending) {
        return (
            <div className="flex flex-col gap-4">
                <Skeleton className="h-16 w-full" />
                <Skeleton className="h-10 w-full" />
                <Skeleton className="h-20 w-full" />
            </div>
        );
    }

    if (query.isError || !payment) {
        return (
            <LoadFailed
                message={refusalText(query.error, t('refundRequest.loadFailed'))}
                retryLabel={t('retry')}
                onRetry={() => void query.refetch()}
            />
        );
    }

    const line = (label: string, value: string, strong = false) => (
        <div className="flex items-baseline justify-between gap-4">
            <dt className="text-body text-neutral-600">{label}</dt>
            <dd
                className={
                    strong
                        ? 'text-subtitle font-semibold tabular-nums text-neutral-800'
                        : 'text-body tabular-nums text-neutral-800'
                }
            >
                {value}
            </dd>
        </div>
    );

    return (
        <div className="flex flex-col gap-5">
            <dl className="flex flex-col gap-2 rounded-lg border border-neutral-200 bg-neutral-50 p-4">
                {line(t('refundRequest.paid'), money(payment.payment_amount, currency))}
                {line(t('refundRequest.alreadyRefunded'), money(payment.refunded_amount, currency))}
                {payment.pending_amount > 0 &&
                    line(t('refundRequest.waiting'), money(payment.pending_amount, currency))}
                {line(t('refundRequest.canRefund'), money(refundable, currency), true)}
            </dl>

            {payment.refunds.length > 0 && (
                <div className="flex flex-col gap-2">
                    <h3 className="text-body font-semibold text-neutral-800">
                        {t('refundRequest.earlier')}
                    </h3>
                    <ul className="flex flex-col divide-y divide-neutral-200 rounded-lg border border-neutral-200">
                        {payment.refunds.map((refund) => (
                            <li
                                key={refund.id}
                                className="flex flex-wrap items-center justify-between gap-2 px-3 py-2"
                            >
                                <span className="text-body tabular-nums text-neutral-800">
                                    {money(refund.amount, refund.currency || currency)}
                                </span>
                                <span className="text-caption text-neutral-500">
                                    {refund.refund_date
                                        ? dayText(refund.refund_date)
                                        : instantDayText(refund.created_at)}
                                </span>
                                <RefundStatusChip refund={refund} />
                            </li>
                        ))}
                    </ul>
                </div>
            )}

            {refundable <= 0 ? (
                <Alert>
                    <Info className="size-4" />
                    <AlertDescription>{t('refundRequest.nothingLeft')}</AlertDescription>
                </Alert>
            ) : (
                <Form {...form}>
                    <form onSubmit={submit} className="flex flex-col gap-4" noValidate>
                        <FormField
                            control={form.control}
                            name="amount"
                            render={({ field: { value, onChange, ...field } }) => (
                                <FormItem>
                                    <FormLabel>{t('refundRequest.amount')}</FormLabel>
                                    <FormControl>
                                        <MyInput
                                            {...field}
                                            inputType="number"
                                            inputMode="decimal"
                                            min={0}
                                            max={refundable}
                                            step="any"
                                            input={value}
                                            onChangeFunction={onChange}
                                            required
                                        />
                                    </FormControl>
                                    <FormDescription>
                                        {t('refundRequest.amountHelp', {
                                            amount: money(refundable, currency),
                                        })}
                                    </FormDescription>
                                    <FormMessage />
                                </FormItem>
                            )}
                        />
                        <FormField
                            control={form.control}
                            name="reason"
                            render={({ field }) => (
                                <FormItem>
                                    <FormLabel>{t('refundRequest.reason')}</FormLabel>
                                    <FormControl>
                                        <Textarea {...field} rows={3} />
                                    </FormControl>
                                    <FormMessage />
                                </FormItem>
                            )}
                        />
                        <Alert>
                            <Info className="size-4" />
                            <AlertDescription className="flex flex-col gap-1">
                                <span>{t('refundRequest.stepsNote')}</span>
                                <span>{t('refundRequest.billsNote')}</span>
                            </AlertDescription>
                        </Alert>
                        <div className="flex flex-col-reverse gap-3 sm:flex-row sm:justify-end">
                            <MyButton type="button" buttonType="secondary" onClick={onClose}>
                                {t('cancel')}
                            </MyButton>
                            <MyButton
                                type="submit"
                                buttonType="primary"
                                disable={form.formState.isSubmitting}
                            >
                                {form.formState.isSubmitting
                                    ? t('refundRequest.submitting')
                                    : t('refundRequest.submit')}
                            </MyButton>
                        </div>
                    </form>
                </Form>
            )}
        </div>
    );
}
