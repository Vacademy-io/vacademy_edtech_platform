import { describe, expect, it, vi } from 'vitest';

vi.mock('@/lib/auth/axiosInstance', () => ({ default: { get: vi.fn(), post: vi.fn() } }));
vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst-1' }));

import { mergeWithDefaults } from '../assessment-settings';
import {
    performanceRemarkBandProblem,
    uncoveredPerformanceRanges,
    type AssessmentSettingsData,
} from '@/types/assessment-settings';

const saved = (performanceRemarks: unknown) =>
    ({ performanceRemarks }) as unknown as Partial<AssessmentSettingsData>;

describe('assessment settings: performance remarks', () => {
    it('keeps the saved ranges through the load-and-save merge', () => {
        const bands = [
            { fromPercent: 80, toPercent: 100, remark: 'Excellent' },
            { fromPercent: 0, toPercent: 50, remark: 'Needs Improvement' },
        ];
        expect(mergeWithDefaults(saved({ bands })).performanceRemarks).toEqual({ bands });
    });

    it('reads missing or malformed settings as no ranges', () => {
        expect(mergeWithDefaults({}).performanceRemarks).toEqual({ bands: [] });
        expect(mergeWithDefaults(saved({ bands: 'x' })).performanceRemarks).toEqual({ bands: [] });
        expect(mergeWithDefaults(saved(null)).performanceRemarks).toEqual({ bands: [] });
    });

    it('turns numbers saved as text back into numbers and keeps half-typed rows', () => {
        const merged = mergeWithDefaults(
            saved({ bands: [{ fromPercent: '60', toPercent: '', remark: 7 }, null] })
        );
        expect(merged.performanceRemarks).toEqual({
            bands: [{ fromPercent: 60, toPercent: null, remark: '' }],
        });
    });

    it('names what is wrong with a range that will be skipped', () => {
        const band = (fromPercent: number | null, toPercent: number | null, remark = 'Good') => ({
            fromPercent,
            toPercent,
            remark,
        });
        expect(performanceRemarkBandProblem(band(50, 80))).toBeNull();
        expect(performanceRemarkBandProblem(band(null, 80))).toBe('missingNumber');
        expect(performanceRemarkBandProblem(band(-1, 80))).toBe('outOfRange');
        expect(performanceRemarkBandProblem(band(50, 120))).toBe('outOfRange');
        expect(performanceRemarkBandProblem(band(90, 80))).toBe('fromAboveTo');
        expect(performanceRemarkBandProblem(band(50, 80, '  '))).toBe('missingRemark');
    });

    it('lists the percentages no range covers, with whole-number ranges counted as touching', () => {
        const band = (fromPercent: number, toPercent: number) => ({
            fromPercent,
            toPercent,
            remark: 'R',
        });
        // "Above 80, below 50" only: 50–80 has no remark.
        expect(uncoveredPerformanceRanges([band(80.01, 100), band(0, 49.99)])).toEqual([
            [49.99, 80.01],
        ]);
        // Whole-number ranges leave no gap.
        expect(
            uncoveredPerformanceRanges([band(0, 39), band(40, 59), band(60, 79), band(80, 100)])
        ).toEqual([]);
        // Missing top and bottom.
        expect(uncoveredPerformanceRanges([band(40, 90)])).toEqual([
            [0, 40],
            [90, 100],
        ]);
        // Incomplete rows are ignored; nothing complete means nothing to report.
        expect(
            uncoveredPerformanceRanges([{ fromPercent: null, toPercent: 50, remark: 'R' }])
        ).toEqual([]);
    });
});
