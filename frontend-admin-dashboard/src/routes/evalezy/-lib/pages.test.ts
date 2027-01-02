import { describe, expect, it } from 'vitest';
import { copiesFor, formatCount, perPagePrice } from './pages';
import { canAddTeachers, hasUnlimitedTeachers, type PlanAccess } from '../-hooks/usePlanAccess';

const access = (over: Partial<PlanAccess>): PlanAccess => ({
    product: 'evalezy',
    status: 'TRIAL',
    plan_key: null,
    plan_name: null,
    plan_credits: null,
    plan_price_inr: null,
    plan_ends_at: null,
    seat_limit: 1,
    trial_ends_at: null,
    trial_expired: false,
    plans: [],
    plan_validity_months: 12,
    extra_credit_price_inr: 1,
    ...over,
});

describe('pages and copies', () => {
    it('shows a plan as 12-page copies, rounded down', () => {
        expect(copiesFor(35_000)).toBe(2900); // 2,916
        expect(copiesFor(100_000)).toBe(8300); // 8,333
        expect(copiesFor(1_100_000)).toBe(91_600);
        expect(copiesFor(2000)).toBe(160); // 166
        expect(copiesFor(60)).toBe(5);
        expect(copiesFor(11)).toBe(0);
        expect(copiesFor(null)).toBe(0);
    });

    it('prices one page of a plan to the paisa', () => {
        expect(perPagePrice(25_000, 35_000)).toBe('₹0.71');
        expect(perPagePrice(500_000, 1_100_000)).toBe('₹0.45');
        expect(perPagePrice(32_000, 0)).toBe('');
    });

    it('never shows a part of a page', () => {
        expect(formatCount(34_860.6)).toBe('34,860');
        expect(formatCount(undefined)).toBe('0');
    });
});

describe('teachers on a plan', () => {
    it('a plan with no limit can add any number of teachers', () => {
        const pool = access({ status: 'PLAN', seat_limit: null });
        expect(canAddTeachers(pool)).toBe(true);
        expect(hasUnlimitedTeachers(pool)).toBe(true);
    });

    it('a trial stays at one teacher, a 15-seat plan can add', () => {
        expect(canAddTeachers(access({}))).toBe(false);
        expect(hasUnlimitedTeachers(access({}))).toBe(false);
        expect(canAddTeachers(access({ status: 'PLAN', seat_limit: 15 }))).toBe(true);
        // Payment pending has no plan yet, so no limit means nothing there.
        expect(canAddTeachers(access({ status: 'PAYMENT_PENDING', seat_limit: null }))).toBe(false);
    });
});
