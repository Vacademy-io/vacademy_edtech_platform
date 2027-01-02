import { describe, expect, it } from 'vitest';
import { toMatrix } from '../collections-section';

const row = (field_value: string | null, account: string | null, amount: number) => ({
    field_value,
    account,
    mode: 'CASH',
    amount,
    payments: 1,
    students: 1,
});

describe('collections by branch and account', () => {
    it('adds every mode of an account together and keeps the totals equal', () => {
        const m = toMatrix([
            row('Pune', 'ICICI', 100),
            row('Pune', 'ICICI', 50),
            row('Pune', 'Cash Pune', 20),
            row('Mumbai', 'ICICI', 30),
            row(null, null, 5),
        ]);
        expect(m.accounts).toEqual(['ICICI', 'Cash Pune', '']);
        expect(m.branches.map((b) => [b.branch, b.total])).toEqual([
            ['Pune', 170],
            ['Mumbai', 30],
            ['', 5],
        ]);
        expect(m.branches[0]?.byAccount.ICICI).toBe(150);
        expect(m.total).toBe(205);
        expect(Object.values(m.totals).reduce((a, b) => a + b, 0)).toBe(m.total);
    });
});
