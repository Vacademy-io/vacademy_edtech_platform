/**
 * "Refund" and "Mark returned" for one payment, with their dialogs. What is offered is what
 * the server says this user may do with this payment right now, so a screen can drop this next
 * to its other payment actions without checking anything itself. Renders nothing while refunds
 * are off, while the answer is not in, or when neither applies.
 */
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ArrowCounterClockwise, ArrowUUpLeft } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import type { PaymentStanding } from '@/services/fee-controls';
import { MarkReturnedDialog } from './MarkReturnedDialog';
import { FEE_CONTROLS_NS } from './parts';
import { RefundRequestDialog, type RefundTarget } from './RefundRequestDialog';
import { useFeeControls } from './useFeeControls';
import { usePaymentStanding } from './usePaymentStanding';

interface PaymentRefundActionsProps {
    /**
     * The payment's id, or the id of the fee receipt issued for it: a payment recorded against
     * instalments is listed in Manage Payments by its receipt. The server resolves either.
     */
    paymentLogId: string | null | undefined;
    /**
     * Where the payment stands, when the screen already has it (a list that asked for all its
     * rows at once). Left out, this asks for it.
     */
    standing?: PaymentStanding | null;
    /** `stack`: full-width buttons one under the other. `inline`: small links in a row. */
    layout?: 'stack' | 'inline';
    className?: string;
    /** After a payment was marked returned (it is no longer a paid payment). */
    onReturned?: () => void;
    onRefundRequested?: () => void;
}

export function PaymentRefundActions({
    paymentLogId,
    standing: given,
    layout = 'stack',
    className,
    onReturned,
    onRefundRequested,
}: PaymentRefundActionsProps) {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    const { instituteId, values } = useFeeControls();
    // Asked only when the screen did not hand the answer in.
    const asked = usePaymentStanding(given === undefined ? paymentLogId : null);
    const standing = given === undefined ? asked.standing : given;
    const [refundTarget, setRefundTarget] = useState<RefundTarget | null>(null);
    const [returnedTarget, setReturnedTarget] = useState<RefundTarget | null>(null);

    if (!values.refunds || !instituteId || !standing) return null;
    const offerRefund = standing.can_request_refund;
    const offerReturned = standing.can_mark_returned;
    const dialogOpen = refundTarget !== null || returnedTarget !== null;
    if (!offerRefund && !offerReturned && !dialogOpen) return null;

    // Always the payment itself, whichever id the screen knew it by.
    const target: RefundTarget = {
        paymentLogId: standing.payment_log_id,
        amount: standing.payment_amount,
        currency: standing.currency,
    };
    const stack = layout === 'stack';

    return (
        <>
            <div
                className={cn(
                    stack ? 'flex flex-col gap-2' : 'flex flex-wrap items-center justify-end gap-1',
                    className
                )}
            >
                {offerRefund && (
                    <MyButton
                        type="button"
                        buttonType={stack ? 'secondary' : 'text'}
                        scale={stack ? 'medium' : 'small'}
                        className={cn(stack && 'w-full gap-2')}
                        title={t('actions.refundTitle')}
                        onClick={() => setRefundTarget(target)}
                    >
                        <ArrowCounterClockwise />
                        {t('actions.refund')}
                    </MyButton>
                )}
                {offerReturned && (
                    <MyButton
                        type="button"
                        buttonType={stack ? 'secondary' : 'text'}
                        scale={stack ? 'medium' : 'small'}
                        className={cn(stack && 'w-full gap-2')}
                        title={t('actions.returnedTitle')}
                        onClick={() => setReturnedTarget(target)}
                    >
                        <ArrowUUpLeft />
                        {t('actions.returned')}
                    </MyButton>
                )}
            </div>
            <RefundRequestDialog
                instituteId={instituteId}
                target={refundTarget}
                onClose={() => setRefundTarget(null)}
                onRequested={onRefundRequested}
            />
            <MarkReturnedDialog
                instituteId={instituteId}
                target={returnedTarget}
                onClose={() => setReturnedTarget(null)}
                onReturned={onReturned}
            />
        </>
    );
}
