/**
 * "Refund" and "Mark returned" for one payment, with their dialogs. Renders nothing unless the
 * institute has turned refunds on and the payment is one the server would accept, so a screen
 * can drop this next to its other payment actions without checking anything itself.
 */
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ArrowCounterClockwise, ArrowUUpLeft } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import { canMarkReturned, canRequestRefund } from '@/services/fee-controls';
import { MarkReturnedDialog } from './MarkReturnedDialog';
import { FEE_CONTROLS_NS } from './parts';
import { RefundRequestDialog, type RefundTarget } from './RefundRequestDialog';
import { useFeeControls } from './useFeeControls';

interface PaymentRefundActionsProps {
    paymentLogId: string | null | undefined;
    /** Who took the money: only a hand-recorded payment can be marked returned. */
    vendor: string | null | undefined;
    paymentStatus: string | null | undefined;
    amount?: number | null;
    currency?: string | null;
    /** `stack`: full-width buttons one under the other. `inline`: small links in a row. */
    layout?: 'stack' | 'inline';
    className?: string;
    /** After a payment was marked returned (it is no longer a paid payment). */
    onReturned?: () => void;
    onRefundRequested?: () => void;
}

export function PaymentRefundActions({
    paymentLogId,
    vendor,
    paymentStatus,
    amount,
    currency,
    layout = 'stack',
    className,
    onReturned,
    onRefundRequested,
}: PaymentRefundActionsProps) {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    const { instituteId, values } = useFeeControls();
    const [refundTarget, setRefundTarget] = useState<RefundTarget | null>(null);
    const [returnedTarget, setReturnedTarget] = useState<RefundTarget | null>(null);

    if (!values.refunds || !instituteId || !paymentLogId) return null;
    const offerRefund = canRequestRefund(paymentStatus);
    const offerReturned = canMarkReturned(vendor, paymentStatus);
    if (!offerRefund && !offerReturned) return null;

    const target: RefundTarget = { paymentLogId, amount, currency };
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
