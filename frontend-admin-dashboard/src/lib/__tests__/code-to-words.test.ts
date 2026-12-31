import { describe, expect, it } from 'vitest';
import { codeToWords } from '../formatters';

describe('codeToWords', () => {
    it.each([
        ['WALK_IN', 'Walk in'],
        ['GOOGLE_ADS', 'Google Ads'],
        ['ACTIVE', 'Active'],
        ['BANK TRANSFER', 'Bank transfer'],
        ['before_live', 'Before live'],
        ['WHATSAPP', 'WhatsApp'],
        ['UPI', 'UPI'],
    ])('%s reads as %s', (code, words) => {
        expect(codeToWords(code)).toBe(words);
    });

    it('leaves words that people wrote alone', () => {
        for (const text of ['Class 10 – A', 'Diwali offer', 'Meta (Pune)', 'website']) {
            expect(codeToWords(text)).toBe(text);
        }
    });

    it('is empty for nothing', () => {
        expect(codeToWords(null)).toBe('');
        expect(codeToWords(undefined)).toBe('');
    });
});
