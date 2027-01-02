import { afterEach, describe, expect, it, vi } from 'vitest';
import { getDefaultFormValues, toLocalDateInput } from './AudienceCampaignSchema';

describe('getDefaultFormValues', () => {
    afterEach(() => {
        vi.useRealTimers();
    });

    it('uses the date at call time, not at module load', () => {
        vi.useFakeTimers();
        vi.setSystemTime(new Date(2026, 11, 17, 10, 0, 0));
        expect(getDefaultFormValues().start_date_local).toBe('2026-12-17');
        expect(getDefaultFormValues().end_date_local).toBe('2026-12-24');

        vi.setSystemTime(new Date(2027, 0, 3, 10, 0, 0));
        expect(getDefaultFormValues().start_date_local).toBe('2027-01-03');
        expect(getDefaultFormValues().end_date_local).toBe('2027-01-10');
    });

    it('uses the local calendar day, not UTC', () => {
        // 00:30 local on the 17th is still the 16th in UTC for any zone ahead of UTC.
        expect(toLocalDateInput(new Date(2026, 11, 17, 0, 30, 0))).toBe('2026-12-17');
    });
});
