import { describe, expect, it } from 'vitest';
import { customRailGroupName, railGroupNamingKey } from '@/hooks/useRailGroupLabel';
import type { NamingSettingsType } from '@/routes/settings/-constants/terms';

const row = (key: string, customValue: string, extra: Partial<NamingSettingsType> = {}) =>
    ({ key, customValue, systemValue: '', systemPluralValue: '', customPluralValue: '', ...extra }) as NamingSettingsType;

describe('rail group names from Naming Settings', () => {
    it('maps group ids to naming keys (AI reads as Learning)', () => {
        expect(railGroupNamingKey('ADMISSIONS')).toBe('RailGroupAdmissions');
        expect(railGroupNamingKey('LMS')).toBe('RailGroupLms');
        expect(railGroupNamingKey('AI')).toBe('RailGroupLms');
    });
    it("uses the institute's name when it renamed the group", () => {
        const naming = [row('RailGroupAdmissions', 'Memberships'), row('RailGroupLms', 'Classes')];
        expect(customRailGroupName('ADMISSIONS', naming, 'en')).toBe('Memberships');
        expect(customRailGroupName('LMS', naming, 'hi')).toBe('Classes');
    });
    it('falls back to the translated default when untouched, blank or missing', () => {
        const naming = [row('RailGroupAdmissions', 'Enrolments'), row('RailGroupLms', '  ')];
        expect(customRailGroupName('ADMISSIONS', naming, 'hi')).toBeNull();
        expect(customRailGroupName('LMS', naming, 'en')).toBeNull();
        expect(customRailGroupName('CRM', [], 'en')).toBeNull();
    });
    it('prefers a per-language name', () => {
        const naming = [row('RailGroupLms', 'Classes', { locales: { hi: { customValue: 'कक्षाएँ' } } })];
        expect(customRailGroupName('LMS', naming, 'hi')).toBe('कक्षाएँ');
    });
});
