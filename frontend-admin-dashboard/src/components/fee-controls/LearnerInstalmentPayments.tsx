/**
 * A learner's payments that were recorded against instalments ("Pay installments"). They have
 * no line of their own in the account history, so this is where they are listed and where a
 * refund or a return of one starts. Renders nothing while refunds are off, for staff with no
 * part in refunds, and for a learner with no such payment.
 */
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/utils';
import { PaymentRefundActions } from './PaymentRefundActions';
import { PaymentStandingChip, PaymentStandingLine } from './PaymentStandingParts';
import { FEE_CONTROLS_NS, dayText, modeText, money } from './parts';
import { useLearnerPaymentStandings } from './usePaymentStanding';

export function LearnerInstalmentPayments({
    userId,
    className,
    onChanged,
}: {
    userId: string | null | undefined;
    className?: string;
    /** After one of them was marked returned or had a refund asked for. */
    onChanged?: () => void;
}) {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    const { rows } = useLearnerPaymentStandings(userId);
    const payments = rows.filter((row) => !row.in_account_history);
    if (payments.length === 0) return null;

    return (
        <section className={cn('flex flex-col gap-2', className)}>
            <div className="flex flex-col">
                <h4 className="text-subtitle font-semibold text-neutral-800">
                    {t('learnerPayments.title')}
                </h4>
                <p className="text-caption text-neutral-500">{t('learnerPayments.description')}</p>
            </div>
            <ul className="divide-y divide-neutral-100 overflow-hidden rounded-lg border border-neutral-200">
                {payments.map((payment) => {
                    const returned = payment.refund_state === 'RETURNED';
                    return (
                        <li
                            key={payment.payment_log_id}
                            className="flex flex-wrap items-start justify-between gap-2 px-3 py-2"
                        >
                            <div className="flex min-w-0 flex-col gap-1">
                                <div className="flex flex-wrap items-center gap-2">
                                    <span className="text-body text-neutral-800">
                                        {dayText(payment.payment_date) || t('none')}
                                    </span>
                                    <span className="text-caption text-neutral-500">
                                        {modeText(payment.payment_mode, t('mode.notSet'))}
                                        {payment.payment_reference
                                            ? ` · ${payment.payment_reference}`
                                            : ''}
                                    </span>
                                    <PaymentStandingChip standing={payment} />
                                </div>
                                <PaymentStandingLine standing={payment} />
                            </div>
                            <div className="flex flex-col items-end gap-1">
                                <span
                                    className={cn(
                                        'text-body font-semibold tabular-nums',
                                        returned
                                            ? 'text-neutral-400 line-through'
                                            : 'text-success-600'
                                    )}
                                >
                                    {money(payment.payment_amount, payment.currency)}
                                </span>
                                <PaymentRefundActions
                                    layout="inline"
                                    paymentLogId={payment.payment_log_id}
                                    standing={payment}
                                    onReturned={onChanged}
                                    onRefundRequested={onChanged}
                                />
                            </div>
                        </li>
                    );
                })}
            </ul>
        </section>
    );
}
