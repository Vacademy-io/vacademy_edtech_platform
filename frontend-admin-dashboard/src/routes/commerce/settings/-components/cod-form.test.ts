import { describe, expect, it } from 'vitest';
import { normalizeCheckoutSettings } from './checkout-settings-api';
import {
    checkoutChanged,
    checkoutFormOf,
    checkoutProblems,
    checkoutUpdateBody,
    codChanged,
    codFormOf,
    codProblems,
    codUpdateBody,
    parsePincodes,
    pincodesCsv,
} from './cod-form';

const settings = normalizeCheckoutSettings({
    cod: {
        enabled: false,
        max_order_value: 5000,
        staff_confirm_threshold: 3000,
        max_open_orders_per_phone: 2,
        max_refusals: 2,
        confirm_within_hours: 48,
        blocked_pincodes: ['190002', '190001'],
        platform_enabled: false,
    },
    orders: { refund_shipping_on_rto: true },
    dispatch_promise: { hi: null, en: 'Ships in 2 days' },
    hold_minutes: 15,
    version: 'v-1',
});

describe('COD form', () => {
    it('round-trips the stored values and sends cod, orders and version only', () => {
        const form = codFormOf(settings);
        expect(form.blocked_pincodes).toEqual(['190001', '190002']);
        expect(codProblems(form)).toEqual([]);
        expect(codChanged(settings, form)).toBe(false);
        expect(codChanged(settings, { ...form, max_order_value: '5000.00' })).toBe(false);
        const body = codUpdateBody({ ...form, enabled: true }, settings.version);
        expect(Object.keys(body).sort()).toEqual(['cod', 'orders', 'version']);
        expect(body.cod).toEqual({
            enabled: true,
            max_order_value: 5000,
            staff_confirm_threshold: 3000,
            max_open_orders_per_phone: 2,
            max_refusals: 2,
            confirm_within_hours: 48,
            blocked_pincodes: ['190001', '190002'],
        });
        expect(body.version).toBe('v-1');
    });

    it('refuses the same values the server refuses', () => {
        const form = codFormOf(settings);
        expect(codProblems({ ...form, max_order_value: '5000.01' })).toEqual(['maxOrderValueCeiling']);
        expect(codProblems({ ...form, max_order_value: '3000', staff_confirm_threshold: '3500' })).toEqual([
            'staffConfirmAboveMax',
        ]);
        expect(codProblems({ ...form, max_order_value: '0' })).toEqual(['maxOrderValue']);
        expect(codProblems({ ...form, staff_confirm_threshold: '10.123' })).toEqual(['staffConfirm']);
        expect(codProblems({ ...form, max_open_orders_per_phone: '0' })).toEqual(['perPhone']);
        expect(codProblems({ ...form, max_refusals: '21' })).toEqual(['refusals']);
        expect(codProblems({ ...form, max_refusals: '0' })).toEqual([]);
        expect(codProblems({ ...form, confirm_within_hours: '169' })).toEqual(['confirmHours']);
    });
});

describe('blocked pincode parser', () => {
    it('reads a CSV with a header, commas and spaces; merges duplicates', () => {
        const parsed = parsePincodes('pincode\n110001\n110002, 110001\r\n"110003"\n\n', ['190001']);
        expect(parsed.bad).toEqual([]);
        expect(parsed.pins).toEqual(['110001', '110002', '110003', '190001']);
        expect(parsed.duplicates).toBe(1);
        expect(parsed.tooMany).toBe(false);
    });

    it('refuses a leading 0 and other non-pincodes with their line numbers', () => {
        const parsed = parsePincodes('110001\n012345\n11000\nabcdef 110002');
        expect(parsed.bad).toEqual([
            { line: 2, value: '012345' },
            { line: 3, value: '11000' },
            { line: 4, value: 'abcdef' },
        ]);
        expect(parsed.pins).toEqual(['110001', '110002']);
    });

    it('a duplicate of an existing pincode is merged, not added twice', () => {
        const parsed = parsePincodes('190001', ['190001']);
        expect(parsed.pins).toEqual(['190001']);
        expect(parsed.duplicates).toBe(1);
    });

    it('501 distinct pincodes are refused; 500 are fine', () => {
        const list = (n: number) => Array.from({ length: n }, (_, i) => String(110000 + i)).join('\n');
        expect(parsePincodes(list(500)).tooMany).toBe(false);
        const over = parsePincodes(list(501));
        expect(over.tooMany).toBe(true);
        expect(codProblems({ ...codFormOf(settings), blocked_pincodes: over.pins })).toEqual(['pincodes']);
    });

    it('downloads a one-column CSV that parses back to the same list', () => {
        const csv = pincodesCsv(['190002', '190001']);
        expect(csv).toBe('pincode\n190001\n190002\n');
        expect(parsePincodes(csv).pins).toEqual(['190001', '190002']);
    });
});

describe('checkout form', () => {
    it('round-trips; blank promises are sent as null; hold 5..60', () => {
        const form = checkoutFormOf(settings);
        expect(form).toEqual({ dispatch_hi: '', dispatch_en: 'Ships in 2 days', hold_minutes: '15' });
        expect(checkoutChanged(settings, form)).toBe(false);
        expect(checkoutUpdateBody({ ...form, dispatch_en: ' ' }, 'v-1')).toEqual({
            dispatch_promise: null,
            hold_minutes: 15,
            version: 'v-1',
        });
        expect(checkoutProblems({ ...form, hold_minutes: '4' })).toEqual(['holdMinutes']);
        expect(checkoutProblems({ ...form, hold_minutes: '61' })).toEqual(['holdMinutes']);
        expect(checkoutProblems({ ...form, hold_minutes: '60' })).toEqual([]);
        expect(checkoutProblems({ ...form, dispatch_hi: 'x'.repeat(121) })).toEqual(['dispatchHi']);
        expect(checkoutProblems({ ...form, dispatch_en: 'x'.repeat(120) })).toEqual([]);
    });
});
