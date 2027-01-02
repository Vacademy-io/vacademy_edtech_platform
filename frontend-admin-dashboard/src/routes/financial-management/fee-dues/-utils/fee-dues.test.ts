import { describe, expect, it } from 'vitest';
import type { TFunction } from 'i18next';
import type { FeeDue } from '../-services/fee-dues';
import { duesCsv, holdText, matchesSearch, totalsByCurrency } from './fee-dues';

const t = ((key: string, opts?: Record<string, unknown>) =>
    opts?.date ? `${key}:${opts.date}` : key) as unknown as TFunction;

const row = (over: Partial<FeeDue> = {}): FeeDue => ({
    kind: 'INVOICE',
    invoice_id: 'i1',
    invoice_number: 'INV-7',
    user_plan_id: null,
    user_id: 'u1',
    learner_name: 'Asha Rao',
    email: 'asha@example.com',
    mobile: '9876543210',
    description: 'Term 2',
    amount: 1000,
    currency: 'INR',
    due_date: '2026-12-01',
    days_overdue: 20,
    held: false,
    hold_until: null,
    centre_id: null,
    ...over,
});

describe('fee dues utils', () => {
    it('searches name, email, mobile and invoice number', () => {
        expect(matchesSearch(row(), 'asha')).toBe(true);
        expect(matchesSearch(row(), '98765')).toBe(true);
        expect(matchesSearch(row(), 'inv-7')).toBe(true);
        expect(matchesSearch(row(), 'term')).toBe(false);
        expect(matchesSearch(row(), '  ')).toBe(true);
    });

    it('totals each currency on its own, largest first', () => {
        expect(
            totalsByCurrency([row(), row({ amount: 500 }), row({ currency: 'AED', amount: 3000 })])
        ).toEqual([
            { currency: 'AED', total: 3000 },
            { currency: 'INR', total: 1500 },
        ]);
    });

    it('says how long reminders are held', () => {
        expect(holdText(t, row())).toBeNull();
        expect(holdText(t, row({ held: true }))).toBe('heldUntilEnded');
        expect(holdText(t, row({ held: true, hold_until: '2026-12-30' }))).toMatch(/^heldUntil:/);
    });

    it('exports days overdue on the overdue tab only', () => {
        const overdue = duesCsv(t, [row({ held: true })], 'overdue').split('\n');
        expect(overdue[0]).toContain('csv.daysOverdue');
        expect(overdue[1]).toContain(',20,csv.heldUntilEnded');
        const today = duesCsv(t, [row({ kind: 'MEMBERSHIP', invoice_number: null })], 'due_today');
        expect(today.split('\n')[0]).not.toContain('csv.daysOverdue');
    });
});
