import { describe, expect, it } from 'vitest';
import type { TFunction } from 'i18next';
import type { DisplaySettingsData } from '@/types/display-settings';
import type { FeeLearner, FeeMoney } from '../-services/student-fees';
import {
    FEES_PAGE,
    FEES_TAB,
    feesCsv,
    formatDay,
    moneyAcross,
    showsStudentFees,
    whatsAppNumber,
    withStudentFees,
} from './fees';

const t = ((key: string) => key) as unknown as TFunction;

const settings = (visible: boolean, pages: Record<string, boolean>): DisplaySettingsData =>
    ({
        sidebar: [
            {
                id: FEES_TAB,
                visible,
                subTabs: Object.entries(pages).map(([id, v]) => ({ id, visible: v, route: '', order: 1 })),
            },
            { id: 'other', visible: false },
        ],
        sidebarCategories: [{ id: 'FINANCE', visible: false, default: false, order: 1 }],
    }) as unknown as DisplaySettingsData;

const pagesOf = (s: DisplaySettingsData) =>
    Object.fromEntries((s.sidebar[0]!.subTabs ?? []).map((p) => [p.id, p.visible]));

describe('giving a role Student Fees', () => {
    it('opens only that page for a role that had no payment pages', () => {
        const next = withStudentFees(settings(false, { 'manage-payments-sub': true, [FEES_PAGE]: true }), true);
        expect(pagesOf(next)).toEqual({ 'manage-payments-sub': false, [FEES_PAGE]: true });
        expect(next.sidebarCategories?.[0]?.visible).toBe(true);
        expect(next.sidebar[1]?.visible).toBe(false);
        expect(showsStudentFees(next)).toBe(true);
    });

    it('leaves the pages a role already has alone', () => {
        const next = withStudentFees(settings(true, { 'manage-payments-sub': true, [FEES_PAGE]: false }), true);
        expect(pagesOf(next)).toEqual({ 'manage-payments-sub': true, [FEES_PAGE]: true });
    });

    it('takes back only that page, and hides the tab once nothing is left in it', () => {
        const kept = withStudentFees(settings(true, { 'manage-payments-sub': true, [FEES_PAGE]: true }), false);
        expect(kept.sidebar[0]?.visible).toBe(true);
        expect(showsStudentFees(kept)).toBe(false);
        const empty = withStudentFees(settings(true, { 'manage-payments-sub': false, [FEES_PAGE]: true }), false);
        expect(empty.sidebar[0]?.visible).toBe(false);
    });

    it('is off while the tab is off, whatever the page says', () => {
        expect(showsStudentFees(settings(false, { [FEES_PAGE]: true }))).toBe(false);
    });
});

describe('figures', () => {
    const row = (currency: string, overdue: number) => ({ currency, overdue }) as FeeMoney;

    it('never adds currencies together and drops the empty ones', () => {
        const text = moneyAcross([row('INR', 500), row('AED', 1), row('USD', 0)], (r) => r.overdue);
        expect(text.split(' + ')).toHaveLength(2);
        expect(moneyAcross([], (r) => r.overdue, 'INR')).toContain('0');
    });

    it('keeps a calendar date on its day', () => {
        expect(formatDay('2026-12-01')).toContain('1');
        expect(formatDay(null)).toBe('');
    });

    it('adds the country code only to a bare Indian number', () => {
        expect(whatsAppNumber('098765 43210', 'INR')).toBe('919876543210');
        expect(whatsAppNumber('+971 50 123 4567', 'AED')).toBe('971501234567');
        expect(whatsAppNumber('5551234567', 'USD')).toBe('5551234567');
    });
});

describe('export', () => {
    it('quotes cells and keeps a formula from running', () => {
        const row = {
            full_name: '=HYPERLINK("x")',
            mobile_number: '+919876543210',
            batches: [{ package_session_id: 'a', name: 'Physics, A' }],
            centres: [],
            status: 'PAID',
            total: 100,
        } as unknown as FeeLearner;
        const line = feesCsv(t, [row], false).split('\n')[1]!;
        expect(line).toContain(`"'=HYPERLINK(""x"")"`);
        expect(line).toContain(`'+919876543210`);
        expect(line).toContain('"Physics, A"');
        expect(feesCsv(t, [row], true)).toContain('col.centre');
        expect(feesCsv(t, [row], false)).not.toContain('col.centre');
    });
});
