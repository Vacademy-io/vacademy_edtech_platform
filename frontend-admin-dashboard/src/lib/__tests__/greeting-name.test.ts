import { describe, expect, it } from 'vitest';
import { greetingName } from '../greeting-name';

describe('greetingName', () => {
    it('uses the first name', () => {
        expect(greetingName('Riya Kapoor')).toBe('Riya');
        expect(greetingName('  Silveroak   Admin ')).toBe('Silveroak');
    });
    it('keeps a title with the name that follows it', () => {
        expect(greetingName('Dr. Meera Deshpande')).toBe('Dr. Meera');
        expect(greetingName('Prof Anil Kumar Rao')).toBe('Prof Anil');
        expect(greetingName('MRS. Sharma')).toBe('MRS. Sharma');
    });
    it('does not treat an ordinary first name as a title', () => {
        expect(greetingName('Drishti Shah')).toBe('Drishti');
        expect(greetingName('Sri')).toBe('Sri');
    });
    it('returns an empty string when there is no name', () => {
        expect(greetingName(undefined)).toBe('');
        expect(greetingName('   ')).toBe('');
    });
});
