import { describe, expect, it } from 'vitest';
import { fmtDate, fmtRange, fmtSlots, statusLine } from './format';

describe('syllabus formatting', () => {
    it('formats dates and ranges', () => {
        expect(fmtDate('2026-03-25')).toBe('25 Mar 2026');
        expect(fmtRange('2026-01-01', '2026-03-25')).toBe('1 Jan – 25 Mar 2026');
        expect(fmtRange('2026-12-10', '2027-01-06')).toBe('10 Dec 2026 – 6 Jan 2027');
        expect(fmtRange(null, null)).toBe('Not planned');
    });

    it('names slots', () => {
        expect(fmtSlots('WEEKS', 1, 12)).toBe('Weeks 1–12');
        expect(fmtSlots('WEEKS', 49, 49)).toBe('Week 49');
        expect(fmtSlots('CLASSES', 3, 5)).toBe('Classes 3–5');
    });

    it('describes batch status', () => {
        const base = {
            behind_portions: 5,
            ahead_portions: 0,
            behind_slots: 2,
            slot_unit: 'WEEKS' as const,
            due_portions: 10,
            taught_portions: 5,
            total_portions: 48,
            current_slot: 6,
        };
        expect(statusLine({ ...base, state: 'BEHIND' })).toBe('Behind by 5 portions (about 2 weeks)');
        expect(statusLine({ ...base, state: 'AHEAD', ahead_portions: 1 })).toBe('Ahead by 1 portion');
        expect(statusLine({ ...base, state: 'ON_SCHEDULE' })).toBe('On schedule');
    });
});
