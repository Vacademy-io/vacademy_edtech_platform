import { describe, expect, it } from 'vitest';
import type { ShippingRule } from './shipping-api';
import { normalizeShippingRule } from './shipping-api';
import {
    exampleQuote,
    formOf,
    newTierRow,
    shippingChanged,
    shippingProblems,
    shippingRuleBody,
    unreachableTiers,
    withBasis,
    type ShippingRuleForm,
} from './shipping-rule-form';

const stored: ShippingRule = normalizeShippingRule({
    id: 'rule-1',
    basis: 'ORDER_VALUE',
    tiers: [
        { up_to: null, charge: 0 },
        { up_to: 500, charge: 80 },
        { up_to: 1000, charge: 50 },
    ],
    free_above: 1500,
    cod_charge: 0,
    tax_class_id: null,
    status: 'ACTIVE',
});

const flat = (charge: string, freeAbove = ''): ShippingRuleForm => ({
    basis: 'FLAT',
    tiers: [newTierRow('', charge)],
    free_above: freeAbove,
    cod_charge: '',
    tax_class_id: '',
});

const codes = (form: ShippingRuleForm, mode: string | null = 'UNREGISTERED') =>
    shippingProblems(form, mode).map((p) => (p.row === undefined ? p.code : `${p.code}:${p.row}`));

describe('shipping rule form', () => {
    it('round-trips a stored rule: tiers sorted, open tier last, unchanged', () => {
        const form = formOf(stored);
        expect(form.tiers.map((row) => row.up_to)).toEqual(['500', '1000', '']);
        expect(form.cod_charge).toBe('');
        expect(codes(form)).toEqual([]);
        expect(shippingChanged(stored, form)).toBe(false);
        const body = shippingRuleBody(form, stored.id);
        expect(body).toEqual({
            basis: 'ORDER_VALUE',
            tiers: [
                { up_to: 500, charge: 80 },
                { up_to: 1000, charge: 50 },
                { up_to: null, charge: 0 },
            ],
            free_above: 1500,
            cod_charge: null,
            tax_class_id: null,
            replaces_id: 'rule-1',
        });
    });

    it('no stored rule: a flat form, always a change, replaces_id null', () => {
        const empty = normalizeShippingRule({});
        const form = formOf(empty);
        expect(form.basis).toBe('FLAT');
        expect(codes(form)).toEqual(['tierCharge:0']);
        const filled = { ...form, tiers: [newTierRow('', '80')] };
        expect(shippingChanged(empty, filled)).toBe(true);
        expect(shippingRuleBody(filled, empty.id)).toMatchObject({
            tiers: [{ up_to: null, charge: 80 }],
            replaces_id: null,
        });
    });

    it('refuses bad amounts, missing or unordered limits', () => {
        expect(codes(flat('80.555'))).toEqual(['tierCharge:0']);
        expect(codes(flat('80', 'abc'))).toEqual(['freeAbove']);
        const tiered: ShippingRuleForm = {
            ...flat(''),
            basis: 'ORDER_VALUE',
            tiers: [newTierRow('1000', '50'), newTierRow('500', '80'), newTierRow('', '0')],
        };
        expect(codes(tiered)).toEqual(['tierOrder:1']);
        const missing = { ...tiered, tiers: [newTierRow('', '50'), newTierRow('', '0')] };
        expect(codes(missing)).toEqual(['tierUpTo:0']);
        const grams = { ...tiered, basis: 'WEIGHT' as const, tiers: [newTierRow('500.5', '50'), newTierRow('', '0')] };
        expect(codes(grams)).toEqual(['tierUpTo:0']);
    });

    it('a charged rule needs a tax class in REGULAR mode only', () => {
        expect(codes(flat('80'), 'REGULAR')).toEqual(['taxClassRequired']);
        expect(codes(flat('0'), 'REGULAR')).toEqual([]);
        expect(codes({ ...flat('0'), cod_charge: '30' }, 'REGULAR')).toEqual(['taxClassRequired']);
        expect(codes({ ...flat('80'), tax_class_id: 'tc-1' }, 'REGULAR')).toEqual([]);
        expect(codes(flat('80'), 'UNREGISTERED')).toEqual([]);
        expect(codes(flat('80'), null)).toEqual([]);
    });

    it('prices the example the way checkout does: inclusive limits, free from the limit', () => {
        const form = formOf(stored);
        expect(exampleQuote(form, 500)).toEqual({ base: 80, charge: 80, free: false });
        expect(exampleQuote(form, 500.01)).toEqual({ base: 50, charge: 50, free: false });
        expect(exampleQuote(form, 1200)).toEqual({ base: 0, charge: 0, free: false });
        expect(exampleQuote(flat('80', '1500'), 1499)).toEqual({ base: 80, charge: 80, free: false });
        expect(exampleQuote(flat('80', '1500'), 1500)).toEqual({ base: 80, charge: 0, free: true });
        const weight: ShippingRuleForm = {
            ...flat(''),
            basis: 'WEIGHT',
            tiers: [newTierRow('1000', '60'), newTierRow('', '120')],
        };
        expect(exampleQuote(weight, 900, 1000)?.charge).toBe(60);
        expect(exampleQuote(weight, 900, 1001)?.charge).toBe(120);
        expect(exampleQuote(flat('x'), 100)).toBeNull();
    });

    it('warns about bands that start at or above the free limit', () => {
        const form: ShippingRuleForm = {
            ...formOf(stored),
            free_above: '1000',
        };
        expect(unreachableTiers(form)).toEqual([2]);
        expect(unreachableTiers({ ...form, free_above: '' })).toEqual([]);
        expect(unreachableTiers({ ...form, basis: 'WEIGHT' })).toEqual([]);
    });

    it('switching basis keeps the first charge and clears the limits', () => {
        const toFlat = withBasis(formOf(stored), 'FLAT');
        expect(toFlat.tiers.map((row) => row.charge)).toEqual(['80']);
        const toWeight = withBasis(flat('80'), 'WEIGHT');
        expect(toWeight.tiers.map((row) => [row.up_to, row.charge])).toEqual([
            ['', '80'],
            ['', ''],
        ]);
    });
});
