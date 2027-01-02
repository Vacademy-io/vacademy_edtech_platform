import { describe, expect, it } from 'vitest';
import { filterFieldType } from './field-type';

describe('filterFieldType', () => {
    const opts = ['Veterinarian', 'Other'];

    it('treats stored DROPDOWN in any case as a dropdown', () => {
        expect(filterFieldType('DROPDOWN', opts)).toBe('dropdown');
        expect(filterFieldType('dropdown', opts)).toBe('dropdown');
        expect(filterFieldType(' Dropdown ', opts)).toBe('dropdown');
    });

    it('treats radio and multi-select fields with options as a dropdown', () => {
        expect(filterFieldType('RADIO', opts)).toBe('dropdown');
        expect(filterFieldType('multi_select', opts)).toBe('dropdown');
    });

    it('falls back to text for a choice field with no options', () => {
        expect(filterFieldType('DROPDOWN', [])).toBe('text');
        expect(filterFieldType('DROPDOWN', undefined)).toBe('text');
    });

    it('maps NUMBER to number and anything else to text', () => {
        expect(filterFieldType('NUMBER')).toBe('number');
        expect(filterFieldType('TEXT')).toBe('text');
        expect(filterFieldType('email')).toBe('text');
        expect(filterFieldType(undefined)).toBe('text');
    });
});
