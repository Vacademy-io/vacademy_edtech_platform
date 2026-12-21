/**
 * A UPI payment made on the QR of a Razorpay checkout that had already closed (dismissed, or
 * timed out while the UPI app was open). Razorpay cannot link it to the order and refunds it by
 * itself; the server writes it onto the learner's pending order under this key of
 * `payment_specific_data`, so the admin can tell the learner what happened to the money.
 */
export const CLOSED_CHECKOUT_QR_KEY = 'closed_checkout_qr_payments';

export interface ClosedCheckoutQrPayment {
    payment_id: string;
    amount: number | null;
    currency: string | null;
    vpa: string | null;
    utr: string | null;
    paid_at: string | null;
    refund_id: string | null;
    refund_amount: number | null;
    refund_status: string | null;
    refunded_at: string | null;
}

const str = (value: unknown): string | null =>
    typeof value === 'string' && value.trim() !== '' ? value : null;
const num = (value: unknown): number | null =>
    typeof value === 'number' && Number.isFinite(value) ? value : null;

/** The closed-checkout QR payments recorded on a payment log; empty when there are none. */
export const readClosedCheckoutQrPayments = (raw?: string | null): ClosedCheckoutQrPayment[] => {
    if (!raw || !raw.includes(CLOSED_CHECKOUT_QR_KEY)) return [];
    let data: unknown;
    try {
        data = JSON.parse(raw);
    } catch {
        return [];
    }
    const list = (data as Record<string, unknown> | null)?.[CLOSED_CHECKOUT_QR_KEY];
    if (!Array.isArray(list)) return [];
    return list.flatMap((item) => {
        if (!item || typeof item !== 'object') return [];
        const e = item as Record<string, unknown>;
        const paymentId = str(e.payment_id);
        if (!paymentId) return [];
        return [
            {
                payment_id: paymentId,
                amount: num(e.amount),
                currency: str(e.currency),
                vpa: str(e.vpa),
                utr: str(e.utr),
                paid_at: str(e.paid_at),
                refund_id: str(e.refund_id),
                refund_amount: num(e.refund_amount),
                refund_status: str(e.refund_status),
                refunded_at: str(e.refunded_at),
            },
        ];
    });
};

/** "Refunded" once Razorpay has sent the money back, else "Refund in progress". */
export const closedCheckoutQrRefundLabel = (payment: ClosedCheckoutQrPayment): string =>
    (payment.refund_status || '').toLowerCase() === 'processed' ? 'Refunded' : 'Refund in progress';

/**
 * The table tag for a payment log: "QR paid · refunded" once Razorpay has refunded every such
 * payment on it, "QR paid · refund in progress" before that; null when there are none.
 */
export const closedCheckoutQrTag = (raw?: string | null): string | null => {
    const payments = readClosedCheckoutQrPayments(raw);
    if (payments.length === 0) return null;
    const allRefunded = payments.every((p) => closedCheckoutQrRefundLabel(p) === 'Refunded');
    return allRefunded ? 'QR paid · refunded' : 'QR paid · refund in progress';
};
