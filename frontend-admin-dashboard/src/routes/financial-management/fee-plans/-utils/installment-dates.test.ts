import { describe, expect, it } from 'vitest';
import {
    hasInstallmentDateOrderError,
    installmentDateOrderError,
    toDateInputValue,
} from './installment-dates';

describe('toDateInputValue', () => {
    it('gives the local calendar date, not the UTC one', () => {
        // Local midnight on 1 April: toISOString() would say 31 March anywhere east of UTC.
        expect(toDateInputValue(new Date(2026, 3, 1))).toBe('2026-04-01');
        expect(toDateInputValue(new Date(2026, 11, 31, 23, 59))).toBe('2026-12-31');
    });

    it('pads month and day', () => {
        expect(toDateInputValue(new Date(2027, 0, 7))).toBe('2027-01-07');
    });
});

describe('instalment date order', () => {
    const inst = { startDate: '2026-04-01', endDate: '2026-06-30', dueDate: '2026-07-07' };

    it('accepts end and due dates on or after the start', () => {
        expect(installmentDateOrderError(inst)).toEqual({ end: false, due: false });
        expect(installmentDateOrderError({ ...inst, dueDate: '2026-04-01' }).due).toBe(false);
    });

    it('flags an end or due date before the start', () => {
        expect(installmentDateOrderError({ ...inst, endDate: '2026-03-31' })).toEqual({ end: true, due: false });
        expect(installmentDateOrderError({ ...inst, dueDate: '2026-03-15' })).toEqual({ end: false, due: true });
    });

    it('ignores blank dates', () => {
        expect(installmentDateOrderError({ startDate: '', dueDate: '2026-01-01' })).toEqual({ end: false, due: false });
    });

    it('checks only fee types paid in instalments', () => {
        const bad = { ...inst, dueDate: '2026-03-01' };
        expect(hasInstallmentDateOrderError([{ hasInstallment: true, installments: [inst, bad] }])).toBe(true);
        expect(hasInstallmentDateOrderError([{ hasInstallment: false, installments: [bad] }])).toBe(false);
        expect(hasInstallmentDateOrderError([{ hasInstallment: true, installments: [inst] }])).toBe(false);
    });
});
