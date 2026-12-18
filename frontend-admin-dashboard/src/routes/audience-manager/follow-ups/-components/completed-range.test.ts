import { describe, expect, it } from 'vitest';
import { COMPLETED_DEFAULT_RANGE, completedParam, completedWindow } from './completed-range';

const span = (w: { closedFrom?: string; closedTo?: string }) =>
    new Date(w.closedTo!).getTime() - new Date(w.closedFrom!).getTime();
const HOUR = 3_600_000;

describe('completedWindow', () => {
    it('opens on today, midnight to midnight', () => {
        const midnight = new Date();
        midnight.setHours(0, 0, 0, 0);
        const w = completedWindow(COMPLETED_DEFAULT_RANGE, '', '');
        expect(new Date(w.closedFrom!)).toEqual(midnight);
        midnight.setDate(midnight.getDate() + 1);
        expect(new Date(w.closedTo!)).toEqual(midnight);
    });

    it('asks for exactly 24 hours on that choice', () => {
        expect(span(completedWindow(completedParam('hour24'), '', ''))).toBe(24 * HOUR);
    });

    it('includes the last day whole, as the server leaves `to` out', () => {
        const w = completedWindow('CUSTOM', '2026-12-10', '2026-12-12');
        expect(new Date(w.closedFrom!)).toEqual(new Date(2026, 11, 10));
        expect(new Date(w.closedTo!)).toEqual(new Date(2026, 11, 13));
    });

    it('asks for no window on all time or a half-picked range', () => {
        expect(completedWindow('ALL', '', '')).toEqual({});
        expect(completedWindow('CUSTOM', '2026-12-10', '')).toEqual({});
    });
});
