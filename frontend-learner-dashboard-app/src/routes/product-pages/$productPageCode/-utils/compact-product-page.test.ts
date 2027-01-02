import { describe, expect, it, vi } from 'vitest';

vi.mock('axios', () => ({ default: { get: vi.fn() } }));
vi.mock('@/constants/urls', () => ({ GET_PRODUCT_PAGE_BY_CODE: () => 'https://api.test/by-code' }));

import { expandCompactProductPage } from './compact-product-page';

const planA = { id: 'a', name: 'A', actual_price: 10 };
const planB = { id: 'b', name: 'B', actual_price: 20 };

describe('expandCompactProductPage', () => {
    it('puts each mapping plan back and drops the compact keys', () => {
        const out = expandCompactProductPage({
            code: 'x',
            payment_plans: [planA, planB],
            mappings: [
                { enroll_invite_id: 'i1', payment_plan: null, payment_plan_ref: 0 },
                { enroll_invite_id: 'i2', payment_plan: null, payment_plan_ref: 1 },
                { enroll_invite_id: 'i3', payment_plan: null, payment_plan_ref: 0 },
            ],
            aggregated_custom_fields: [],
        }) as any;
        expect(out.payment_plans).toBeUndefined();
        expect(out.mappings.map((m: any) => m.payment_plan.id)).toEqual(['a', 'b', 'a']);
        expect(out.mappings.every((m: any) => !('payment_plan_ref' in m))).toBe(true);
        // each mapping owns its copy
        expect(out.mappings[0].payment_plan).not.toBe(out.mappings[2].payment_plan);
        expect(out.code).toBe('x');
    });

    it('refills the invite list of an applies_to_all field from the mappings; leaves partial ones', () => {
        const out = expandCompactProductPage({
            payment_plans: [],
            mappings: [{ enroll_invite_id: 'i1' }, { enroll_invite_id: 'i2' }, { enroll_invite_id: 'i2' }],
            aggregated_custom_fields: [
                { field: { id: 'f1' }, enroll_invite_ids: [], applies_to_all: true },
                { field: { id: 'f2' }, enroll_invite_ids: ['i2'] },
            ],
        }) as any;
        expect(out.aggregated_custom_fields[0].enroll_invite_ids).toEqual(['i1', 'i2']);
        expect('applies_to_all' in out.aggregated_custom_fields[0]).toBe(false);
        expect(out.aggregated_custom_fields[1].enroll_invite_ids).toEqual(['i2']);
    });

    it('passes a full (non-compact) response through untouched', () => {
        const full = {
            mappings: [{ enroll_invite_id: 'i1', payment_plan: planA }],
            aggregated_custom_fields: [{ enroll_invite_ids: ['i1'] }],
        };
        expect(expandCompactProductPage(full)).toBe(full);
        expect(expandCompactProductPage(null)).toBeNull();
        expect(expandCompactProductPage('x' as any)).toBe('x');
    });

    it('a plan-less mapping keeps payment_plan as it was', () => {
        const out = expandCompactProductPage({
            payment_plans: [planA],
            mappings: [{ enroll_invite_id: 'i1', payment_plan: null }],
            aggregated_custom_fields: [],
        }) as any;
        expect(out.mappings[0].payment_plan).toBeNull();
    });
});
