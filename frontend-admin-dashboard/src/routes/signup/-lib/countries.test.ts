import { describe, expect, it } from 'vitest';
import { countryNames, guessCountry, INDIA } from './countries';

describe('sign-up countries', () => {
    it('lists India first, then the rest by name, with no repeats', () => {
        const names = countryNames();
        expect(names[0]).toBe(INDIA);
        expect(names).toContain('United Arab Emirates');
        expect(names).toContain('United States');
        expect(new Set(names).size).toBe(names.length);
        const rest = names.slice(1);
        expect([...rest].sort((a, b) => a.localeCompare(b))).toEqual(rest);
    });

    it('takes an Indian phone number as India and another number as unknown', () => {
        expect(guessCountry('919425677707')).toBe(INDIA);
        expect(guessCountry('971501234567')).toBe('');
        expect(guessCountry('14155550123')).toBe('');
    });
});
