import { describe, expect, it } from 'vitest';
import {
    closedCheckoutQrRefundLabel,
    closedCheckoutQrTag,
    readClosedCheckoutQrPayments,
} from '../closedCheckoutQr';

const stored = JSON.stringify({
    originalRequest: { amount: 25 },
    closed_checkout_qr_payments: [
        {
            payment_id: 'pay_T1',
            amount: 25,
            currency: 'INR',
            vpa: '9000000001@bank',
            utr: '600000000001',
            paid_at: '2026-12-20T02:38:49Z',
            refund_id: 'rfnd_T1',
            refund_amount: 25,
            refund_status: 'processed',
            refunded_at: '2026-12-20T02:39:22Z',
        },
        { amount: 10 },
    ],
});

describe('readClosedCheckoutQrPayments', () => {
    it('reads the recorded payments and skips entries with no payment id', () => {
        const payments = readClosedCheckoutQrPayments(stored);
        expect(payments).toHaveLength(1);
        expect(payments[0]).toMatchObject({
            payment_id: 'pay_T1',
            utr: '600000000001',
            refund_id: 'rfnd_T1',
        });
        expect(closedCheckoutQrRefundLabel(payments[0]!)).toBe('Refunded');
    });

    it('is empty for an ordinary gateway payment or unreadable data', () => {
        expect(readClosedCheckoutQrPayments(null)).toEqual([]);
        expect(readClosedCheckoutQrPayments('{"originalRequest":{}}')).toEqual([]);
        expect(readClosedCheckoutQrPayments('closed_checkout_qr_payments{')).toEqual([]);
    });

    it('says the refund is in progress until Razorpay has processed it', () => {
        const [payment] = readClosedCheckoutQrPayments(
            JSON.stringify({
                closed_checkout_qr_payments: [{ payment_id: 'pay_T2', refund_status: 'created' }],
            })
        );
        expect(closedCheckoutQrRefundLabel(payment!)).toBe('Refund in progress');
    });
});

describe('closedCheckoutQrTag', () => {
    it('says refunded only once Razorpay has processed the refund', () => {
        expect(closedCheckoutQrTag(stored)).toBe('QR paid · refunded');
        expect(
            closedCheckoutQrTag(
                JSON.stringify({
                    closed_checkout_qr_payments: [
                        { payment_id: 'pay_T2', refund_status: 'created' },
                    ],
                })
            )
        ).toBe('QR paid · refund in progress');
        expect(closedCheckoutQrTag('{"originalRequest":{}}')).toBeNull();
    });
});
