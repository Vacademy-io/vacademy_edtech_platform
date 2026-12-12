import { describe, expect, it, vi } from 'vitest';

vi.mock('@/lib/auth/axiosInstance', () => ({ default: {} }));
vi.mock('@/constants/urls', () => ({ BASE_URL: '' }));

import { billedFrom, type OptionalFee } from './optional-fees';

const bus: OptionalFee = {
    id: 'bus',
    name: 'Transport',
    total: 12000,
    taken: false,
    owed: 0,
    installments: [
        { due_date: '2026-07-01', amount: 3000 },
        { due_date: '2026-10-01', amount: 3000 },
        { due_date: '2027-01-01', amount: 3000 },
        { due_date: '2027-04-01', amount: 3000 },
    ],
};

describe('billedFrom', () => {
    it('bills only what falls due from the day they start', () => {
        expect(billedFrom(bus, '2026-06-01')).toEqual({ count: 4, amount: 12000 });
        expect(billedFrom(bus, '2026-10-01')).toEqual({ count: 3, amount: 9000 });
        expect(billedFrom(bus, '2026-10-02')).toEqual({ count: 2, amount: 6000 });
    });
    it('bills nothing once every instalment is past', () => {
        expect(billedFrom(bus, '2027-05-01')).toEqual({ count: 0, amount: 0 });
    });
    it('bills a part with no schedule as one amount', () => {
        expect(billedFrom({ ...bus, installments: [], total: 5000 }, '2027-05-01')).toEqual({
            count: 1,
            amount: 5000,
        });
    });
});
