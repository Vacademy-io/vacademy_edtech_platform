import { describe, expect, it } from 'vitest';
import {
    formatDuration,
    formatRate,
    formatRating,
    platformKey,
    platformLabelKey,
    rangeLengthDays,
    rateTone,
    ratingTone,
} from './dashboard-format';

describe('dashboard date range', () => {
    it('counts both end days', () => {
        expect(rangeLengthDays('2026-09-23', '2026-09-27')).toBe(5);
    });

    it('a reversed or unparseable range has no length', () => {
        expect(rangeLengthDays('2026-09-27', '2026-09-01')).toBe(0);
        expect(rangeLengthDays('', '2026-09-01')).toBe(0);
    });
});

describe('dashboard number formatting', () => {
    it('shows a dash, not 0%, when there was nothing to divide by', () => {
        expect(formatRate(null)).toBe('—');
        expect(formatRate(0)).toBe('0%');
        expect(formatRate(0.482)).toBe('48%');
        expect(formatRating(null)).toBe('—');
        expect(formatRating(4.64)).toBe('4.6');
    });

    it('formats minutes as hours and minutes with caller-supplied units', () => {
        const units = { h: 'h', m: 'm' };
        expect(formatDuration(45, units)).toBe('45m');
        expect(formatDuration(80, units)).toBe('1h 20m');
        expect(formatDuration(120, units)).toBe('2h');
        expect(formatDuration(null, units)).toBe('—');
    });

    it('bands rates and ratings into tones', () => {
        expect(rateTone(0.8)).toBe('success');
        expect(rateTone(0.5)).toBe('warning');
        expect(rateTone(0.2)).toBe('danger');
        expect(rateTone(null)).toBe('neutral');
        expect(ratingTone(4.2)).toBe('success');
        expect(ratingTone(3.1)).toBe('warning');
        expect(ratingTone(2)).toBe('danger');
    });

    it('folds unknown platforms into "other" and makes space-free label keys', () => {
        expect(platformKey('bbb')).toBe('bbb');
        expect(platformKey('teams')).toBe('other');
        expect(platformLabelKey('google meet')).toBe('google_meet');
    });
});
