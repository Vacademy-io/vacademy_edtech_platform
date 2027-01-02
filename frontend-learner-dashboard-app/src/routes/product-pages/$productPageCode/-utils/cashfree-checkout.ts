import { Capacitor } from '@capacitor/core';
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
    const resultUrl = `${getCashfreeReturnUrl()}?${params.toString()}`;
    // In the mobile app the full-page checkout breaks: the app WebView sends any
    // page on another site to the phone's browser, so Cashfree's pages leave the
    // app half way. There Cashfree opens as a popup inside the app instead.
    const inApp = Capacitor.isNativePlatform();
    const checkoutResult = await cashfree.checkout({
        paymentSessionId: session.paymentSessionId,
        returnUrl: resultUrl,
        ...(inApp ? { redirectTarget: '_modal' as const } : {}),
    });
    if (checkoutResult?.error) return { ok: false, message: checkoutResult.error.message || null };
    // The popup closes when the payment ends, whatever its result, and nothing
    // redirects: /payment-result checks the order and shows the outcome.
    if (inApp && checkoutResult?.paymentDetails) window.location.href = resultUrl;
    return { ok: true };
};
