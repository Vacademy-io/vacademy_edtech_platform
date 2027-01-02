/**
 * Records that a hand-recorded payment (a cheque, a transfer) came back unpaid. The bills it
 * paid become due again at once; there is no approval step and no undo.
 */
import { useMemo } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { WarningCircle } from '@phosphor-icons/react';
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
import { Textarea } from '@/components/ui/textarea';
import {
    DAY_CLOSE_QUERY_KEY,
    PAYMENT_STANDING_QUERY_KEY,
    REFUNDS_QUERY_KEY,
    markPaymentReturned,
} from '@/services/fee-controls';
import { FEE_CONTROLS_NS, money, useFeeRefusalToast } from './parts';
import type { RefundTarget } from './RefundRequestDialog';

/**
 * Every cached view a returned payment changes: the payments table and its cards, the due
 * lists, and the learner's side view. The same views a void changes.
 */
export const QUERY_KEYS_TOUCHED_BY_PAYMENT_CHANGE: string[][] = [
    ['payment-logs-all'],
    ['payment-billing-summary'],
    ['payment-billing-summary-dash'],
    ['payment-outstanding-learners'],
    ['payment-instalment-forecast'],
    ['payment-outstanding-dash'],
    ['payment-analytics'],
    ['collection-summary-dash'],
    ['payment-log-invoices'],
    ['user-account-summary'],
    ['user-account-ledger'],
    ['user-invoices'],
    ['cpo-side-view'],
    [REFUNDS_QUERY_KEY],
    [DAY_CLOSE_QUERY_KEY],
    [PAYMENT_STANDING_QUERY_KEY],
];

interface MarkReturnedDialogProps {
    instituteId: string;
    target: RefundTarget | null;
    onClose: () => void;
    onReturned?: () => void;
}

interface ReturnedFormValues {
    reason: string;
    chargeAmount: string;
    chargeTitle: string;
}

export function MarkReturnedDialog({
    instituteId,
    target,
    onClose,
    onReturned,
}: MarkReturnedDialogProps) {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    return (
        <MyDialog
            open={target !== null}
            onOpenChange={(next) => {
                if (!next) onClose();
            }}
            heading={t('returned.title')}
            dialogWidth="max-w-xl"
        >
            {target && (
                <MarkReturnedBody
                    key={target.paymentLogId}
                    instituteId={instituteId}
                    target={target}
                    onClose={onClose}
                    onReturned={onReturned}
                />
            )}
        </MyDialog>
    );
}

function MarkReturnedBody({
    instituteId,
    target,
    onClose,
    onReturned,
}: {
    instituteId: string;
    target: RefundTarget;
    onClose: () => void;
    onReturned?: () => void;
}) {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    const queryClient = useQueryClient();
    const showRefusal = useFeeRefusalToast();

    const schema = useMemo(
        () =>
            z.object({
                reason: z
                    .string()
                    .trim()
                    .min(1, t('returned.errors.reasonRequired'))
                    .max(2000, t('returned.errors.reasonTooLong')),
                chargeAmount: z.string().refine((value) => {
                    if (value.trim() === '') return true;
                    const n = Number(value.trim());
                    return Number.isFinite(n) && n > 0;
                }, t('returned.errors.charge')),
                chargeTitle: z.string().max(200, t('returned.errors.titleTooLong')),
            }),
        [t]
    );

    const form = useForm<ReturnedFormValues>({
        resolver: zodResolver(schema),
        defaultValues: { reason: '', chargeAmount: '', chargeTitle: '' },
        mode: 'onBlur',
    });
    const hasCharge = form.watch('chargeAmount').trim() !== '';

    const submit = form.handleSubmit(async (values) => {
        try {
            const charge = values.chargeAmount.trim();
            await markPaymentReturned({
                instituteId,
                paymentLogId: target.paymentLogId,
                reason: values.reason,
                chargeAmount: charge ? Number(charge) : null,
                chargeTitle: charge ? values.chargeTitle : undefined,
            });
            QUERY_KEYS_TOUCHED_BY_PAYMENT_CHANGE.forEach((queryKey) =>
                queryClient.invalidateQueries({ queryKey })
            );
            toast.success(t('returned.done'));
            onReturned?.();
            onClose();
        } catch (error) {
            showRefusal(error, t('returned.failed'));
        }
    });

    return (
        <Form {...form}>
            <form onSubmit={submit} className="flex flex-col gap-4" noValidate>
                <Alert>
                    <WarningCircle className="size-4" />
                    <AlertDescription className="flex flex-col gap-1">
                        <span>
                            {typeof target.amount === 'number'
                                ? t('returned.warningAmount', {
                                      amount: money(target.amount, target.currency),
                                  })
                                : t('returned.warning')}
                        </span>
                        <span>{t('returned.noUndo')}</span>
                    </AlertDescription>
                </Alert>
                <FormField
                    control={form.control}
                    name="reason"
                    render={({ field }) => (
                        <FormItem>
                            <FormLabel>{t('returned.reason')}</FormLabel>
                            <FormControl>
                                <Textarea
                                    {...field}
                                    rows={3}
                                    placeholder={t('returned.reasonPlaceholder')}
                                />
                            </FormControl>
                            <FormMessage />
                        </FormItem>
                    )}
                />
                <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                    <FormField
                        control={form.control}
                        name="chargeAmount"
                        render={({ field: { value, onChange, ...field } }) => (
                            <FormItem>
                                <FormLabel>{t('returned.charge')}</FormLabel>
                                <FormControl>
                                    <MyInput
                                        {...field}
                                        inputType="number"
                                        inputMode="decimal"
                                        min={0}
                                        step="any"
                                        input={value}
                                        onChangeFunction={onChange}
                                    />
                                </FormControl>
                                <FormDescription>{t('returned.chargeHelp')}</FormDescription>
                                <FormMessage />
                            </FormItem>
                        )}
                    />
                    {hasCharge && (
                        <FormField
                            control={form.control}
                            name="chargeTitle"
                            render={({ field: { value, onChange, ...field } }) => (
                                <FormItem>
                                    <FormLabel>{t('returned.chargeTitle')}</FormLabel>
                                    <FormControl>
                                        <MyInput
                                            {...field}
                                            inputType="text"
                                            inputPlaceholder={t('returned.chargeTitlePlaceholder')}
                                            input={value}
                                            onChangeFunction={onChange}
                                        />
                                    </FormControl>
                                    <FormMessage />
                                </FormItem>
                            )}
                        />
                    )}
                </div>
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
                            ? t('returned.submitting')
                            : t('returned.submit')}
                    </MyButton>
                </div>
            </form>
        </Form>
    );
}
