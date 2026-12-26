import { describe, expect, it } from 'vitest';
import { normalizeCheckoutSettings, normalizeReturnPolicy, type ReturnPolicy } from './checkout-settings-api';
import {
    MAX_POLICY_TEXT,
    formOf,
    policyOf,
    returnsChanged,
    returnsProblems,
    returnsUpdateBody,
    toggleReason,
} from './returns-settings-form';

const policy: ReturnPolicy = {
    window_days: 7,
    allowed_reasons: ['DEFECTIVE', 'WRONG_ITEM', 'DAMAGED_IN_TRANSIT'],
    photo_required: false,
    return_shipping_paid_by: 'SELLER',
    policy_text: { hi: '', en: '' },
};

describe('returns settings form', () => {
    it('round-trips the stored policy unchanged', () => {
        const form = formOf(policy);
        expect(returnsProblems(form)).toEqual([]);
        expect(policyOf(form)).toEqual(policy);
        expect(returnsChanged(policy, form)).toBe(false);
    });

    it('keeps the reasons in the fixed list order and drops duplicates', () => {
        const form = toggleReason(toggleReason(formOf(policy), 'OTHER', true), 'DEFECTIVE', true);
        expect(form.allowed_reasons).toEqual(['DEFECTIVE', 'WRONG_ITEM', 'DAMAGED_IN_TRANSIT', 'OTHER']);
        expect(toggleReason(form, 'WRONG_ITEM', false).allowed_reasons).toEqual([
            'DEFECTIVE',
            'DAMAGED_IN_TRANSIT',
            'OTHER',
        ]);
    });

    it('refuses a window of 366 days and accepts 0 and 365', () => {
        expect(returnsProblems({ ...formOf(policy), window_days: '366' })).toContain('windowDays');
        expect(returnsProblems({ ...formOf(policy), window_days: '' })).toContain('windowDays');
        expect(returnsProblems({ ...formOf(policy), window_days: '1.5' })).toContain('windowDays');
        expect(returnsProblems({ ...formOf(policy), window_days: '365' })).toEqual([]);
        expect(returnsProblems({ ...formOf(policy), window_days: '0' })).toEqual([]);
    });

    it('refuses no reasons while returns are on, allows it at 0 days', () => {
        const none = { ...formOf(policy), allowed_reasons: [] };
        expect(returnsProblems(none)).toEqual(['reasons']);
        expect(returnsProblems({ ...none, window_days: '0' })).toEqual([]);
    });

    it('refuses policy text over 2,000 characters per language', () => {
        const long = 'a'.repeat(MAX_POLICY_TEXT + 1);
        expect(returnsProblems({ ...formOf(policy), policy_text: { hi: long, en: '' } })).toEqual(['textHi']);
        expect(returnsProblems({ ...formOf(policy), policy_text: { hi: '', en: long } })).toEqual(['textEn']);
        expect(
            returnsProblems({ ...formOf(policy), policy_text: { hi: 'a'.repeat(MAX_POLICY_TEXT), en: '' } })
        ).toEqual([]);
    });

    it('sends only the returns key and the version, text trimmed', () => {
        const form = { ...formOf(policy), window_days: '10', policy_text: { hi: '  x ', en: 'y' } };
        const body = returnsUpdateBody(form, 'abcd1234abcd1234');
        expect(Object.keys(body).sort()).toEqual(['returns', 'version']);
        expect(body.returns).toEqual({ ...policy, window_days: 10, policy_text: { hi: 'x', en: 'y' } });
        expect(returnsChanged(policy, form)).toBe(true);
        expect(Object.keys(returnsUpdateBody(form, null))).toEqual(['returns']);
    });

    it('reads a broken answer as the safe defaults', () => {
        expect(normalizeReturnPolicy(null)).toEqual(policy);
        expect(
            normalizeReturnPolicy({ window_days: -1, allowed_reasons: ['NOPE', 'SIZE'], return_shipping_paid_by: 'X' })
        ).toEqual({ ...policy, allowed_reasons: ['SIZE'] });
        const all = normalizeCheckoutSettings({ returns: policy, version: 'v1' });
        expect(all.returns).toEqual(policy);
        expect(all.version).toBe('v1');
        expect(all.cod.platform_enabled).toBeNull();
        expect(normalizeCheckoutSettings({}).version).toBeNull();
    });
});
