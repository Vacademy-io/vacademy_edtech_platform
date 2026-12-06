/**
 * How a payment's refunds and returns are shown wherever the payment is: a chip for where it
 * stands, and one line with what was paid, what went back and what is left.
 */
import { useTranslation } from 'react-i18next';
import { StatusChip, type StatusType } from '@/components/design-system/status-chips';
import { cn } from '@/lib/utils';
import type { PaymentStanding, RefundState } from '@/services/fee-controls';
import { FEE_CONTROLS_NS, money } from './parts';
import { usePaymentStanding } from './usePaymentStanding';

const STATE_TONE: Record<Exclude<RefundState, 'NONE'>, StatusType> = {
    REFUND_PENDING: 'WARNING',
    PARTLY_REFUNDED: 'INFO',
    REFUNDED: 'INFO',
    RETURNED: 'DANGER',
};

/** Partly refunded, refunded, refund waiting, or returned (bounced). Nothing for a plain payment. */
export function PaymentStandingChip({
    standing,
}: {
    standing: PaymentStanding | null | undefined;
}) {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    if (!standing || standing.refund_state === 'NONE') return null;
    return (
        <StatusChip
            text={t(`standing.state.${standing.refund_state}`)}
            textSize="text-caption"
            status={STATE_TONE[standing.refund_state]}
            showIcon={false}
        />
    );
}

/**
 * "₹3,000 paid · ₹800 refunded · ₹2,200 net", with what is still waiting when a request is
 * open. Nothing for a payment with no refund on it; a returned payment says so instead.
 */
export function PaymentStandingLine({
    standing,
    className,
}: {
    standing: PaymentStanding | null | undefined;
    className?: string;
}) {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    if (!standing || standing.refund_state === 'NONE') return null;
    const cur = standing.currency;
    const parts: string[] = [];
    if (standing.refund_state === 'RETURNED') {
        parts.push(t('standing.returned', { amount: money(standing.payment_amount, cur) }));
    } else {
        parts.push(t('standing.paid', { amount: money(standing.payment_amount, cur) }));
        if (standing.refunded_amount > 0) {
            parts.push(t('standing.refunded', { amount: money(standing.refunded_amount, cur) }));
            parts.push(t('standing.net', { amount: money(standing.net_amount, cur) }));
        }
        if (standing.pending_amount > 0) {
            parts.push(t('standing.pending', { amount: money(standing.pending_amount, cur) }));
        }
    }
    return (
        <span className={cn('text-caption tabular-nums text-neutral-600', className)}>
            {parts.join(' · ')}
        </span>
    );
}

/** The chip for a payment known only by its id (or its receipt's id), for a table row. */
export function PaymentStandingBadge({ id }: { id: string | null | undefined }) {
    const { standing } = usePaymentStanding(id);
    return <PaymentStandingChip standing={standing} />;
}
