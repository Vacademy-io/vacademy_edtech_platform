import { describe, it, expect } from 'vitest';
import {
    CountryRegionTuple,
    findCountry,
    locationKindOf,
    orderLocationFields,
    statesForCountry,
} from './location-fields';

const DATA: CountryRegionTuple[] = [
    ['Åland Islands', 'AX', [['Brändö', 'BR']]],
    ['Australia', 'AU', [['New South Wales', 'NSW'], ['Victoria', 'VIC']]],
    ['Iran, Islamic Republic of', 'IR', [['Tehran', '23']]],
    ['New Zealand', 'NZ', [['Auckland', 'AUK']]],
];

const f = (id: string, name: string) => ({ id, name });

describe('locationKindOf', () => {
    it('reads the kind from the field name', () => {
        expect(locationKindOf('Country')).toBe('country');
        expect(locationKindOf('State')).toBe('state');
        expect(locationKindOf('City/Village')).toBe('city');
        expect(locationKindOf('Ethnicity')).toBeNull();
        expect(locationKindOf('Mission Statement')).toBeNull();
        expect(locationKindOf('Country Code')).toBeNull();
    });
});

describe('orderLocationFields', () => {
    it('groups Country, State, City at the first one’s slot (VetEd order)', () => {
        const fields = [
            f('job', 'Job Title'),
            f('state', 'State'),
            f('role', 'Workspace Role'),
            f('zip', 'Zip/Postal Code'),
            f('city', 'City'),
            f('country', 'Country'),
            f('clinic', 'Clinic Name'),
        ];
        expect(orderLocationFields(fields).map((x) => x.id)).toEqual([
            'job',
            'country',
            'state',
            'city',
            'role',
            'zip',
            'clinic',
        ]);
    });

    it('leaves a form with a single location field alone', () => {
        const fields = [f('a', 'Job Title'), f('city', 'City'), f('b', 'Clinic')];
        expect(orderLocationFields(fields)).toBe(fields);
    });
});

describe('statesForCountry', () => {
    it('matches the stored country however it is spelled', () => {
        expect(statesForCountry('Australia', DATA)).toEqual(['New South Wales', 'Victoria']);
        expect(statesForCountry('australia ', DATA)).toEqual(['New South Wales', 'Victoria']);
        expect(statesForCountry('AU', DATA)).toEqual(['New South Wales', 'Victoria']);
        expect(findCountry('Aland Islands', DATA)?.[1]).toBe('AX');
        expect(findCountry('Iran', DATA)?.[1]).toBe('IR');
    });

    it('returns nothing for an unknown or empty country', () => {
        expect(statesForCountry('Atlantis', DATA)).toEqual([]);
        expect(statesForCountry('', DATA)).toEqual([]);
        expect(statesForCountry(undefined, DATA)).toEqual([]);
    });
});
