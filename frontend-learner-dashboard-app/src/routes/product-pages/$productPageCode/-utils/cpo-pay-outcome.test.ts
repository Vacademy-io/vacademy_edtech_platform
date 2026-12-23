import { describe, expect, it } from 'vitest';
import { cpoPayOutcomeOf } from './cpo-pay-outcome';

/** Every answer OpenCpoFeeService.payInstallments gives, and what the step must make of it. */
describe('cpoPayOutcomeOf', () => {
    it('opens the Razorpay order the server made (response_data)', () => {
        expect(
            cpoPayOutcomeOf({
                order_id: 'log-1',
                response_data: { razorpayOrderId: 'order_1', razorpayKeyId: 'rzp_key', paymentStatus: 'PAYMENT_PENDING' },
            })
        ).toEqual({ kind: 'razorpay', orderId: 'order_1', keyId: 'rzp_key' });
    });

    it('still reads a top-level order and key', () => {
        expect(cpoPayOutcomeOf({ order_id: 'order_1', razorpay_key_id: 'rzp_key' })).toEqual({
            kind: 'razorpay',
            orderId: 'order_1',
            keyId: 'rzp_key',
        });
    });

    it('follows a hosted payment page: Easebuzz / PhonePe redirectUrl, Stripe invoice paymentUrl', () => {
        expect(cpoPayOutcomeOf({ order_id: 'log-1', response_data: { redirectUrl: 'https://pay.example/e' } })).toEqual({
            kind: 'redirect',
            paymentUrl: 'https://pay.example/e',
        });
        expect(cpoPayOutcomeOf({ order_id: 'log-1', response_data: { paymentUrl: 'https://pay.example/s' } })).toEqual({
            kind: 'redirect',
            paymentUrl: 'https://pay.example/s',
        });
    });

    it('opens Cashfree checkout for a session — never a success', () => {
        expect(
            cpoPayOutcomeOf({
                order_id: 'log-1',
                response_data: { paymentSessionId: 'session_1', environment: 'production', paymentStatus: 'PAYMENT_PENDING' },
            })
        ).toEqual({ kind: 'cashfree', paymentSessionId: 'session_1', environment: 'production' });
    });

    it('finishes a synchronous charge (Stripe, Eway) and the server\'s status-only answers', () => {
        expect(cpoPayOutcomeOf({ order_id: 'log-1', response_data: { paymentStatus: 'PAID' } })).toEqual({
            kind: 'done',
            paid: true,
        });
        expect(cpoPayOutcomeOf({ status: 'PAID', response_data: { paymentStatus: 'PAID' } })).toEqual({
            kind: 'done',
            paid: true,
        });
        expect(cpoPayOutcomeOf({ status: 'PAYMENT_PENDING', response_data: { paymentStatus: 'PAYMENT_PENDING' } })).toEqual({
            kind: 'done',
            paid: false,
        });
    });

    it('a gateway answer with nothing to pay on is not a success', () => {
        expect(cpoPayOutcomeOf({ order_id: 'log-1', response_data: { paymentStatus: 'PAYMENT_PENDING' } })).toEqual({
            kind: 'unpayable',
        });
        expect(cpoPayOutcomeOf({ order_id: 'log-1', response_data: { paymentStatus: 'FAILED' } })).toEqual({
            kind: 'unpayable',
        });
        expect(cpoPayOutcomeOf(null)).toEqual({ kind: 'unpayable' });
    });
});
