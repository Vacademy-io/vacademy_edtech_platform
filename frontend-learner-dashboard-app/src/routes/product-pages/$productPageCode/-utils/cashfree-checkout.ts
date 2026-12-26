import { load as loadCashfree } from '@cashfreepayments/cashfree-js';
import { getCashfreeReturnUrl } from '@/services/cashfree-payment';

export interface CashfreeSession {
    paymentSessionId: string;
    /** "sandbox" | "production": the environment the session was made in. */
    environment?: string | null;
}

/**
 * Opens Cashfree checkout for a payment session the server made. On success the
 * browser leaves for Cashfree and comes back to /payment-result, which waits for
 * the payment to be confirmed. Resolves with what went wrong otherwise:
 * `unavailable` when the SDK could not load, or Cashfree's own message.
 */
export const openCashfreeCheckout = async (
    session: CashfreeSession,
    order: { orderId?: string | null; instituteId: string }
): Promise<{ ok: true } | { ok: false; message: string | null }> => {
    // The SDK mode must match the environment the session was made in:
    // a sandbox SDK rejects a production session ("Broken Link!").
    const mode =
        session.environment === 'sandbox' || session.environment === 'production'
            ? session.environment
            : import.meta.env.VITE_CASHFREE_SANDBOX === 'true'
              ? 'sandbox'
              : 'production';
    const cashfree = await loadCashfree({ mode });
    if (!cashfree) return { ok: false, message: null };
    const params = new URLSearchParams();
    if (order.orderId) params.set('orderId', order.orderId);
    params.set('instituteId', order.instituteId);
    const checkoutResult = await cashfree.checkout({
        paymentSessionId: session.paymentSessionId,
        returnUrl: `${getCashfreeReturnUrl()}?${params.toString()}`,
    });
    if (checkoutResult?.error) return { ok: false, message: checkoutResult.error.message || null };
    return { ok: true };
};
