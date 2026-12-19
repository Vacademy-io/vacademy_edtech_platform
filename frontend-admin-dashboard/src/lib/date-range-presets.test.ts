import { describe, expect, it } from 'vitest';
import {
    dayRangeLength,
    dayRangeToDates,
    dayRangeToIso,
    hourPresetBetween,
    maskTypedDay,
    matchDateRange,
    presetForDays,
    resolveDateRange,
    typedToDay,
} from './date-range-presets';

const NOW = new Date(2026, 11, 18, 15, 30);

describe('date range presets', () => {
    it('counts today as one of the days', () => {
        expect(resolveDateRange('today', NOW)).toEqual({ start: '2026-12-18', end: '2026-12-18' });
        expect(resolveDateRange('last7', NOW)).toEqual({ start: '2026-12-12', end: '2026-12-18' });
        expect(dayRangeLength(resolveDateRange('last30', NOW))).toBe(30);
        expect(dayRangeLength(resolveDateRange('next7', NOW))).toBe(7);
    });

    it('resolves months and the April to March financial year', () => {
        expect(resolveDateRange('thisFy', NOW).start).toBe('2026-04-01');
        expect(resolveDateRange('thisFy', new Date(2027, 1, 5)).start).toBe('2026-04-01');
        expect(resolveDateRange('last3Months', NOW).start).toBe('2026-10-01');
        expect(resolveDateRange('lastMonth', new Date(2027, 2, 31))).toEqual({
            start: '2027-02-01',
            end: '2027-02-28',
        });
        expect(resolveDateRange('all', NOW)).toEqual({ start: '', end: '' });
    });

    it('matches a range back to its preset, but never to an hour preset', () => {
        const today = { start: '2026-12-18', end: '2026-12-18' };
        expect(matchDateRange(today, ['hour1', 'today'], NOW)).toBe('today');
        expect(matchDateRange({ start: '2026-12-02', end: '2026-12-18' }, ['last7'], NOW)).toBeNull();
        expect(presetForDays(90)).toBe('last90');
        expect(presetForDays(24)).toBeUndefined();
    });

    it('covers the whole first and last day in local time', () => {
        const { from, to } = dayRangeToDates({ start: '2026-12-12', end: '2026-12-18' });
        expect(from).toEqual(new Date(2026, 11, 12, 0, 0, 0, 0));
        expect(to).toEqual(new Date(2026, 11, 18, 23, 59, 59, 999));
    });

    it('makes 24 hours exact, up to now, and recognises it again', () => {
        const range = { ...resolveDateRange('hour24', NOW), preset: 'hour24' as const };
        const { from, to } = dayRangeToDates(range, NOW);
        expect(from).toEqual(new Date(2026, 11, 17, 15, 30));
        expect(to).toEqual(NOW);
        expect(hourPresetBetween(from!.toISOString(), to!.toISOString())).toBe('hour24');
    });

    it('never takes a whole day for 24 hours', () => {
        const { from, to } = dayRangeToDates(resolveDateRange('today', NOW), NOW);
        expect(hourPresetBetween(from!.getTime(), to!.getTime())).toBeUndefined();
        expect(hourPresetBetween('', '')).toBeUndefined();
    });

    it('treats an empty or impossible date as no limit instead of crashing', () => {
        expect(dayRangeToIso({ start: '2026-13-45', end: '' })).toEqual({ start: '', end: '' });
        expect(dayRangeToDates({ start: '', end: '2026-12-18' }).from).toBeUndefined();
    });

    it('adds slashes while typing and lets them be deleted', () => {
        expect(maskTypedDay('1812')).toBe('18/12');
        expect(maskTypedDay('1/2/2026')).toBe('01/02/2026');
        expect(maskTypedDay('2026-12-18')).toBe('18/12/2026');
        expect(maskTypedDay('18/1', '18/12')).toBe('18/1');
    });

    it('reads a typed date only once it is complete and real', () => {
        expect(typedToDay('18/12/2026')).toBe('2026-12-18');
        expect(typedToDay('18/12/20')).toBeUndefined();
        expect(typedToDay('31/02/2026')).toBeUndefined();
    });
});
