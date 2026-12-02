import { describe, expect, it } from 'vitest';
import type { CustomFieldSettingsData } from '@/services/custom-field-settings';
import {
    buildLearnerCustomFieldColumns,
    buildSystemFieldColumns,
    EXPORTABLE_SYSTEM_FIELD_KEYS,
    withUniqueLabels,
} from './export-profile-columns';

const settings = (partial: Partial<CustomFieldSettingsData>): CustomFieldSettingsData =>
    ({
        systemFields: [],
        fixedFields: [],
        instituteFields: [],
        customFields: [],
        fieldGroups: [],
        ...partial,
    }) as unknown as CustomFieldSettingsData;

describe('buildSystemFieldColumns', () => {
    it('offers every profile field with standard names when Settings is unavailable', () => {
        const columns = buildSystemFieldColumns(undefined);

        expect(columns.map((c) => c.key)).toEqual([...EXPORTABLE_SYSTEM_FIELD_KEYS]);
        expect(columns.find((c) => c.key === 'ADDRESS_LINE')?.label).toBe('Address');
        expect(columns.find((c) => c.key === 'DATE_OF_BIRTH')?.label).toBe('Date of Birth');
    });

    it("uses the institute's own name and leaves out fields it switched off", () => {
        const columns = buildSystemFieldColumns(
            settings({
                systemFields: [
                    {
                        key: 'CITY',
                        defaultValue: 'City',
                        customValue: 'Town',
                        order: 1,
                        visibility: true,
                    },
                    {
                        key: 'GENDER',
                        defaultValue: 'Gender',
                        customValue: 'Gender',
                        order: 2,
                        visibility: false,
                    },
                ],
            })
        );

        expect(columns.find((c) => c.key === 'CITY')?.label).toBe('Town');
        expect(columns.some((c) => c.key === 'GENDER')).toBe(false);
        // Settings order first: CITY (order 1) leads the list.
        expect(columns[0]?.key).toBe('CITY');
    });

    it('matches a legacy camelCase Settings key to its standard field', () => {
        const columns = buildSystemFieldColumns(
            settings({
                systemFields: [
                    {
                        key: 'fatherName',
                        defaultValue: 'fatherName',
                        customValue: 'Papa',
                        order: 1,
                        visibility: true,
                    },
                ],
            })
        );

        expect(columns.find((c) => c.key === 'FATHER_NAME')?.label).toBe('Papa');
    });

    it('never offers the columns the sheet already has', () => {
        const keys = buildSystemFieldColumns(undefined).map((c) => c.key);

        expect(keys).not.toContain('FULL_NAME');
        expect(keys).not.toContain('EMAIL');
        expect(keys).not.toContain('MOBILE_NUMBER');
        expect(keys).not.toContain('USERNAME');
    });
});

describe('buildLearnerCustomFieldColumns', () => {
    it('lists live custom fields once each, keyed by field id', () => {
        const columns = buildLearnerCustomFieldColumns(
            settings({
                customFields: [
                    { id: 'cf-1', name: 'School' },
                    { id: 'cf-1', name: 'School' },
                    { id: 'cf-2', name: '  ' },
                    { id: 'cf-3', name: 'Roll No' },
                ] as CustomFieldSettingsData['customFields'],
            })
        );

        expect(columns).toEqual([
            { key: 'cf-1', label: 'School' },
            { key: 'cf-3', label: 'Roll No' },
        ]);
    });
});

describe('withUniqueLabels', () => {
    it('suffixes a label that clashes with another header, case-insensitively', () => {
        const columns = withUniqueLabels(
            [
                { key: 'cf-email', label: 'email' },
                { key: 'cf-email-2', label: 'Email' },
                { key: 'CITY', label: 'City' },
            ],
            ['Name', 'Email']
        );

        expect(columns.map((c) => c.label)).toEqual([
            'email (Profile)',
            'Email (Profile 2)',
            'City',
        ]);
    });
});
