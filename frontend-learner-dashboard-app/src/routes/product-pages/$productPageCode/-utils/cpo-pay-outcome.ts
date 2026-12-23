import { isPaidCpoPayment } from './site-cart-housekeeping';

/**
 * What the installment (CPO) checkout has to do with the answer to
 * cpo-pay-installments — a PaymentResponseDTO, whose gateway details sit in
 * `response_data`, not at the top level:
 *
 * - `razorpay`: a Razorpay order to open (response_data.razorpayOrderId + razorpayKeyId).
 * - `redirect`: a hosted payment page (paymentUrl; Easebuzz / PhonePe name it redirectUrl).
 * - `cashfree`: a Cashfree payment session to open checkout with.
 * - `done`: nothing left to pay here — the gateway charged synchronously
 *   (Stripe, Eway: PAID), or the server answered with a status only (the
 *   installments are already settled, or a confirmed payment is being processed).
 * - `unpayable`: a gateway answer with no way to pay. Never a success.
 */
export type CpoPayOutcome =
    | { kind: 'razorpay'; orderId: string; keyId: string }
    | { kind: 'redirect'; paymentUrl: string }
    | { kind: 'cashfree'; paymentSessionId: string; environment: string | null }
    | { kind: 'done'; paid: boolean }
    | { kind: 'unpayable' };

const text = (v: unknown): string => (typeof v === 'string' ? v.trim() : '');

export const cpoPayOutcomeOf = (result: unknown): CpoPayOutcome => {
    const r = (result && typeof result === 'object' ? result : {}) as Record<string, unknown>;
    const data = (r.response_data && typeof r.response_data === 'object' ? r.response_data : {}) as Record<
        string,
        unknown
    >;

    const keyId = text(data.razorpayKeyId) || text(r.razorpay_key_id);
    const orderId = text(data.razorpayOrderId) || (text(r.razorpay_key_id) ? text(r.order_id) : '');
    if (keyId && orderId) return { kind: 'razorpay', orderId, keyId };

    const paymentUrl = text(r.payment_url) || text(data.paymentUrl) || text(data.redirectUrl);
    if (paymentUrl) return { kind: 'redirect', paymentUrl };

    const paymentSessionId = text(data.paymentSessionId) || text(data.payment_session_id);
    if (paymentSessionId) {
        return { kind: 'cashfree', paymentSessionId, environment: text(data.environment) || null };
    }

    if (isPaidCpoPayment(result)) return { kind: 'done', paid: true };
    // The server's status-only answers carry no payment log: the installments
    // were settled already, or a payment the gateway took is being processed.
    if (!text(r.order_id) && text(r.status)) return { kind: 'done', paid: false };
    return { kind: 'unpayable' };
};
