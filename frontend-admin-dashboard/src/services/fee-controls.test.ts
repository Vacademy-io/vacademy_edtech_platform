import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('@/lib/auth/axiosInstance', () => ({ default: { get: vi.fn(), post: vi.fn() } }));

import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import {
    FEE_CONTROL_DEFAULTS,
    anyFeeControlScreen,
    canMarkReturned,
    canRequestRefund,
    cashVariance,
    clampPercent,
    classifyFeeRefusal,
    closeDay,
    feeRefusal,
    fetchDayPreview,
    localDay,
    mergeFeeControlSettings,
    netCollection,
    pendingApprovalCount,
    readBackdateDays,
    readFeeControlSettings,
    readFeeControlsFromInstituteSetting,
    refundAmountError,
    refundableAmount,
    saveFeeControlSettings,
    serverInstant,
    shiftIsoDate,
    todayIso,
} from './fee-controls';

const http = authenticatedAxiosInstance as unknown as {
    get: ReturnType<typeof vi.fn>;
    post: ReturnType<typeof vi.fn>;
};

beforeEach(() => {
    http.get.mockReset();
    http.post.mockReset();
});

describe('readFeeControlSettings', () => {
    it('gives the defaults for a setting that was never saved', () => {
        expect(readFeeControlSettings(null)).toEqual(FEE_CONTROL_DEFAULTS);
        expect(readFeeControlSettings(undefined)).toEqual(FEE_CONTROL_DEFAULTS);
        expect(readFeeControlSettings('nonsense')).toEqual(FEE_CONTROL_DEFAULTS);
        expect(readFeeControlSettings([])).toEqual(FEE_CONTROL_DEFAULTS);
        expect(readFeeControlSettings({})).toEqual(FEE_CONTROL_DEFAULTS);
    });

    it('keeps every default at "nothing changes"', () => {
        expect(FEE_CONTROL_DEFAULTS).toEqual({
            dayClose: false,
            maxBackdateDays: null,
            allowFutureDatedPayments: true,
            discountApproval: false,
            discountAutoApprovePercent: 0,
            refunds: false,
            reverseLedgerOnRetract: false,
            fullVoidUnwind: false,
        });
        expect(anyFeeControlScreen(FEE_CONTROL_DEFAULTS)).toBe(false);
    });

    it('reads switches from booleans and from text', () => {
        const values = readFeeControlSettings({
            dayClose: 'true',
            refunds: true,
            discountApproval: 'TRUE',
            allowFutureDatedPayments: 'false',
            reverseLedgerOnRetract: 'yes',
            fullVoidUnwind: null,
        });
        expect(values.dayClose).toBe(true);
        expect(values.refunds).toBe(true);
        expect(values.discountApproval).toBe(true);
        expect(values.allowFutureDatedPayments).toBe(false);
        expect(values.reverseLedgerOnRetract).toBe(false);
        expect(values.fullVoidUnwind).toBe(false);
    });

    it('leaves future dates allowed unless they are clearly turned off', () => {
        expect(readFeeControlSettings({}).allowFutureDatedPayments).toBe(true);
        expect(
            readFeeControlSettings({ allowFutureDatedPayments: 'maybe' }).allowFutureDatedPayments
        ).toBe(true);
        expect(
            readFeeControlSettings({ allowFutureDatedPayments: false }).allowFutureDatedPayments
        ).toBe(false);
    });

    it('reads the back-date limit as whole days, or no limit', () => {
        expect(readBackdateDays(3)).toBe(3);
        expect(readBackdateDays('7')).toBe(7);
        expect(readBackdateDays(0)).toBe(0);
        expect(readBackdateDays(-1)).toBeNull();
        expect(readBackdateDays(2.5)).toBeNull();
        expect(readBackdateDays('')).toBeNull();
        expect(readBackdateDays(null)).toBeNull();
        expect(readBackdateDays('abc')).toBeNull();
    });

    it('keeps the free discount limit between 0 and 100', () => {
        expect(clampPercent(12.5)).toBe(12.5);
        expect(clampPercent('10')).toBe(10);
        expect(clampPercent(-4)).toBe(0);
        expect(clampPercent(250)).toBe(100);
        expect(clampPercent('x')).toBe(0);
    });

    it('reads the settings out of the institute details JSON', () => {
        const setting = JSON.stringify({
            setting: { FEE_CONTROL_SETTING: { data: { refunds: true, maxBackdateDays: 2 } } },
        });
        const values = readFeeControlsFromInstituteSetting(setting);
        expect(values.refunds).toBe(true);
        expect(values.maxBackdateDays).toBe(2);
        expect(readFeeControlsFromInstituteSetting('{not json')).toEqual(FEE_CONTROL_DEFAULTS);
        expect(readFeeControlsFromInstituteSetting(null)).toEqual(FEE_CONTROL_DEFAULTS);
        expect(readFeeControlsFromInstituteSetting('{"setting":{}}')).toEqual(FEE_CONTROL_DEFAULTS);
    });
});

describe('mergeFeeControlSettings', () => {
    const values = {
        ...FEE_CONTROL_DEFAULTS,
        dayClose: true,
        maxBackdateDays: 5,
        discountAutoApprovePercent: 400,
    };

    it('keeps keys this screen does not know', () => {
        const merged = mergeFeeControlSettings(
            { dayClose: false, somethingElse: { a: 1 }, futureKey: 'kept' },
            values
        );
        expect(merged.somethingElse).toEqual({ a: 1 });
        expect(merged.futureKey).toBe('kept');
        expect(merged.dayClose).toBe(true);
        expect(merged.maxBackdateDays).toBe(5);
        expect(merged.discountAutoApprovePercent).toBe(100);
    });

    it('starts from nothing when no value is stored', () => {
        expect(mergeFeeControlSettings(null, FEE_CONTROL_DEFAULTS)).toEqual(FEE_CONTROL_DEFAULTS);
    });

    it('saves "no limit" as null', () => {
        expect(
            mergeFeeControlSettings({ maxBackdateDays: 9 }, FEE_CONTROL_DEFAULTS).maxBackdateDays
        ).toBeNull();
    });
});

describe('saveFeeControlSettings', () => {
    it('reads the stored value again and sends it back with only its own keys changed', async () => {
        http.get.mockResolvedValue({ data: { data: { refunds: false, other: 'x' } } });
        http.post.mockResolvedValue({ data: {} });

        const saved = await saveFeeControlSettings('inst-1', {
            ...FEE_CONTROL_DEFAULTS,
            refunds: true,
        });

        expect(saved.refunds).toBe(true);
        const [, body, config] = http.post.mock.calls[0] as [
            string,
            { setting_name: string; setting_data: Record<string, unknown> },
            { params: Record<string, string> },
        ];
        expect(body.setting_data.other).toBe('x');
        expect(body.setting_data.refunds).toBe(true);
        expect(config.params).toEqual({ instituteId: 'inst-1', settingKey: 'FEE_CONTROL_SETTING' });
    });

    it('does not save when the stored value cannot be read', async () => {
        http.get.mockRejectedValue(new Error('offline'));
        await expect(saveFeeControlSettings('inst-1', FEE_CONTROL_DEFAULTS)).rejects.toThrow();
        expect(http.post).not.toHaveBeenCalled();
    });
});

describe('refusals', () => {
    const refused = (ex: string) => ({ response: { status: 400, data: { ex } } });

    it('tells the rule from the wording the server uses', () => {
        expect(classifyFeeRefusal('Payments dated on or before 31 Oct 2026 are locked.')).toBe(
            'PERIOD_LOCK'
        );
        expect(classifyFeeRefusal('12 Nov 2026 is closed for this centre.')).toBe('DAY_CLOSED');
        expect(classifyFeeRefusal('12 Nov 2026 is closed.')).toBe('DAY_CLOSED');
        expect(
            classifyFeeRefusal('A payment can be dated at most 3 days back (earliest 28 Nov 2026).')
        ).toBe('BACKDATE_LIMIT');
        expect(classifyFeeRefusal('A payment can only be dated today (1 Dec 2026).')).toBe(
            'BACKDATE_LIMIT'
        );
        expect(classifyFeeRefusal('A payment cannot be dated after today (1 Dec 2026).')).toBe(
            'FUTURE_DATE'
        );
        expect(
            classifyFeeRefusal('A discount needs approval. Raise a concession request instead.')
        ).toBe('NEEDS_APPROVAL');
        expect(
            classifyFeeRefusal(
                "This takes 15% off the plan's fee; up to 10% can be given without approval. Raise a concession request for more."
            )
        ).toBe('NEEDS_APPROVAL');
        expect(
            classifyFeeRefusal(
                'A request cannot be approved or rejected by the person who raised it.'
            )
        ).toBe('OWN_REQUEST');
        expect(
            classifyFeeRefusal(
                'This payment has a refund or a return on record, so it cannot be voided or deleted.'
            )
        ).toBe('HAS_REFUND');
        expect(classifyFeeRefusal('Refunds are not enabled for this institute.')).toBe(
            'NOT_ENABLED'
        );
        expect(classifyFeeRefusal('Access denied: staff only')).toBe('ACCESS_DENIED');
    });

    it('does not guess a rule for other wording', () => {
        expect(classifyFeeRefusal('Amount must be positive')).toBeNull();
        expect(classifyFeeRefusal('')).toBeNull();
        expect(classifyFeeRefusal(null)).toBeNull();
    });

    it('keeps the server sentence as it came', () => {
        expect(feeRefusal(refused('12 Nov 2026 is closed.'))).toEqual({
            kind: 'DAY_CLOSED',
            message: '12 Nov 2026 is closed.',
        });
        expect(feeRefusal(refused('Amount must be positive'))).toEqual({
            kind: null,
            message: 'Amount must be positive',
        });
        expect(
            feeRefusal({ response: { data: { message: 'Access denied: staff only' } } })?.kind
        ).toBe('ACCESS_DENIED');
    });

    it('gives nothing when the server said nothing readable', () => {
        expect(feeRefusal(new Error('Network Error'))).toBeNull();
        expect(feeRefusal({ response: { data: {} } })).toBeNull();
        expect(feeRefusal(null)).toBeNull();
    });
});

describe('refund rules', () => {
    it('offers a refund only on a paid payment', () => {
        expect(canRequestRefund('PAID')).toBe(true);
        expect(canRequestRefund('paid')).toBe(true);
        expect(canRequestRefund('VOIDED')).toBe(false);
        expect(canRequestRefund('BOUNCED')).toBe(false);
        expect(canRequestRefund(null)).toBe(false);
    });

    it('offers "returned" only on a paid payment recorded by hand', () => {
        expect(canMarkReturned('MANUAL', 'PAID')).toBe(true);
        expect(canMarkReturned('offline', 'PAID')).toBe(true);
        expect(canMarkReturned('RAZORPAY', 'PAID')).toBe(false);
        expect(canMarkReturned('MANUAL', 'VOIDED')).toBe(false);
        expect(canMarkReturned(null, 'PAID')).toBe(false);
    });

    it('takes what can go back from the server, never below zero', () => {
        expect(refundableAmount({ refundable_balance: 750, payment_status: 'PAID' })).toBe(750);
        expect(refundableAmount({ refundable_balance: -5, payment_status: 'PAID' })).toBe(0);
        expect(refundableAmount({ refundable_balance: 750, payment_status: 'VOIDED' })).toBe(0);
        expect(refundableAmount(null)).toBe(0);
    });

    it('refuses an amount the way the server would', () => {
        expect(refundAmountError('', 500)).toBe('required');
        expect(refundAmountError('0', 500)).toBe('required');
        expect(refundAmountError('-10', 500)).toBe('required');
        expect(refundAmountError('abc', 500)).toBe('required');
        expect(refundAmountError('10.555', 500)).toBe('decimals');
        expect(refundAmountError('500.01', 500)).toBe('tooMuch');
        expect(refundAmountError('1', 0)).toBe('nothingLeft');
        expect(refundAmountError('500', 500)).toBeNull();
        expect(refundAmountError('499.99', 500)).toBeNull();
        expect(refundAmountError(0.3, 0.1 + 0.2)).toBeNull();
    });

    it('works out the cash difference only once something is counted', () => {
        expect(cashVariance('', 1250)).toBeNull();
        expect(cashVariance(null, 1250)).toBeNull();
        expect(cashVariance('1200', 1250)).toBe(-50);
        expect(cashVariance('1250.50', '1250')).toBe(0.5);
        expect(cashVariance(0, 0)).toBe(0);
    });

    it('keeps collected, refunded and net as separate figures', () => {
        expect(netCollection(10000, 2000)).toEqual({ collected: 10000, refunded: 2000, net: 8000 });
        expect(netCollection('100.10', '0.20')).toEqual({
            collected: 100.1,
            refunded: 0.2,
            net: 99.9,
        });
        expect(netCollection(null, undefined)).toEqual({ collected: 0, refunded: 0, net: 0 });
    });

    it('counts what waits for a decision', () => {
        expect(pendingApprovalCount(null)).toBe(0);
        expect(
            pendingApprovalCount({
                concessions: [
                    { student_fee_payment_id: 'b1', amount: 10, can_decide: true },
                    { student_fee_payment_id: 'b2', amount: 10, can_decide: false },
                ],
                refunds: [
                    {
                        id: 'r1',
                        payment_log_id: 'p1',
                        kind: 'REFUND',
                        amount: 5,
                        status: 'REQUESTED',
                    },
                ],
            })
        ).toBe(3);
    });
});

describe('dates', () => {
    it('prints a calendar day without shifting it', () => {
        const day = localDay('2026-11-30');
        expect(day?.getFullYear()).toBe(2026);
        expect(day?.getMonth()).toBe(10);
        expect(day?.getDate()).toBe(30);
        expect(localDay('')).toBeNull();
        expect(localDay(null)).toBeNull();
    });

    it('reads a server time without a zone as UTC', () => {
        expect(serverInstant('2026-12-01T09:30:00')?.toISOString()).toBe(
            '2026-12-01T09:30:00.000Z'
        );
        expect(serverInstant('2026-12-01T09:30:00Z')?.toISOString()).toBe(
            '2026-12-01T09:30:00.000Z'
        );
        expect(serverInstant('2026-12-01T15:00:00+05:30')?.toISOString()).toBe(
            '2026-12-01T09:30:00.000Z'
        );
        expect(serverInstant(null)).toBeNull();
        expect(serverInstant('nonsense')).toBeNull();
    });

    it('moves a date by whole days', () => {
        expect(todayIso(new Date(2026, 11, 1))).toBe('2026-12-01');
        expect(shiftIsoDate('2026-12-01', 1)).toBe('2026-11-30');
        expect(shiftIsoDate('2026-12-01', 29)).toBe('2026-11-02');
        expect(shiftIsoDate('2026-12-31', -1)).toBe('2027-01-01');
    });
});

describe('day close calls', () => {
    it('asks for the institute itself as NONE and fills what is missing', async () => {
        http.get.mockResolvedValue({ data: { closed: false } });
        const preview = await fetchDayPreview('inst-1', null, '2026-12-01');
        const [, config] = http.get.mock.calls[0] as [string, { params: Record<string, string> }];
        expect(config.params).toEqual({
            instituteId: 'inst-1',
            subOrgId: 'NONE',
            date: '2026-12-01',
        });
        expect(preview.payments).toEqual([]);
        expect(preview.voided).toEqual([]);
        expect(preview.expected.expected_cash).toBe(0);
        expect(preview.business_date).toBe('2026-12-01');
    });

    it('closes the institute itself with no centre id', async () => {
        http.post.mockResolvedValue({ data: { id: 'c1' } });
        await closeDay({
            instituteId: 'inst-1',
            subOrgId: 'NONE',
            businessDate: '2026-12-01',
            countedCash: 1200,
            depositAmount: null,
            note: '  short by fifty ',
        });
        const [, body] = http.post.mock.calls[0] as [string, Record<string, unknown>];
        expect(body).toEqual({
            institute_id: 'inst-1',
            sub_org_id: null,
            business_date: '2026-12-01',
            counted_cash: 1200,
            deposit_amount: null,
            deposit_reference: null,
            note: 'short by fifty',
        });
    });
});
