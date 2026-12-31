import { describe, expect, it } from 'vitest';
import { readableSystemFieldNames } from './custom-field-settings';

describe('readableSystemFieldNames', () => {
    it('replaces a raw key used as the name with the standard label', () => {
        const names = readableSystemFieldNames('MOBILE_NUMBER', 'mobileNumber', 'mobileNumber');
        expect(names.defaultValue).toBe('Mobile Number');
        expect(names.customValue).toBe('Mobile Number');
        expect(readableSystemFieldNames('USERNAME', 'username', 'username').customValue).toBe(
            'Username'
        );
    });
    it('understands the misspelt keys older institutes carry', () => {
        expect(
            readableSystemFieldNames('DATE_OF_BERTH', 'dateOfBerth', 'dateOfBerth').customValue
        ).toBe('Date of Birth');
    });
    it('keeps a name the institute chose', () => {
        const names = readableSystemFieldNames('MOBILE_NUMBER', 'mobileNumber', 'WhatsApp no.');
        expect(names.customValue).toBe('WhatsApp no.');
        expect(names.defaultValue).toBe('Mobile Number');
    });
    it('leaves proper names and unknown fields as they are', () => {
        expect(readableSystemFieldNames('EMAIL', 'Email ID', 'Email ID')).toEqual({
            defaultValue: 'Email ID',
            customValue: 'Email ID',
        });
        expect(readableSystemFieldNames('HOBBY', 'hobby', 'hobby')).toEqual({
            defaultValue: 'hobby',
            customValue: 'hobby',
        });
    });
});
