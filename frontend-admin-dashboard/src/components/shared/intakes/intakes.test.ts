import { describe, expect, it } from 'vitest';
import {
    intakeFilterOptions,
    intakeState,
    nextYearDate,
    nextYearName,
    programmeName,
    toIntakeFilter,
    undecidedValue,
    type Intake,
    intakesToRollOver,
} from './intakes';

const intake = {
    id: 'i1',
    name: '2027-28',
    status: 'ACTIVE',
    opens_on: '2026-12-01',
    closes_on: '2027-03-31',
    programmes: [{ id: 'p1', package_name: 'CBSE', level_name: 'Class 6' }],
} as unknown as Intake;

describe('intakes', () => {
    it('opens and closes on its dates, both days included', () => {
        expect(intakeState(intake, '2026-11-30')).toBe('upcoming');
        expect(intakeState(intake, '2026-12-01')).toBe('open');
        expect(intakeState(intake, '2027-03-31')).toBe('open');
        expect(intakeState(intake, '2027-04-01')).toBe('closed');
        expect(
            intakeState({ status: 'ACTIVE', opens_on: null, closes_on: null }, '2027-04-01')
        ).toBe('open');
        expect(intakeState({ ...intake, status: 'ARCHIVED' }, '2026-12-05')).toBe('archived');
    });

    it('moves the name and dates on by a year', () => {
        expect(nextYearName('2027-28 admissions')).toBe('2028-29 admissions');
        expect(nextYearName('Fall 2027')).toBe('Fall 2028');
        expect(nextYearName('2099/00 and 2027-2028')).toBe('2100/01 and 2028-2029');
        expect(nextYearName('January batch')).toBe('January batch');
        expect(nextYearDate('2028-02-29')).toBe('2029-02-28');
        expect(nextYearDate(null)).toBeNull();
    });

    it('never shows the placeholder level', () => {
        expect(programmeName({ package_name: 'B.Tech', level_name: 'DEFAULT' })).toBe('B.Tech');
        expect(programmeName({ package_name: 'CBSE', level_name: 'Class 6' })).toBe(
            'CBSE · Class 6'
        );
    });

    it('splits the picked filter values into intakes, courses and undecided', () => {
        const values = intakeFilterOptions([intake], 'Not decided').map((o) => o.value);
        expect(toIntakeFilter(values, [intake])).toEqual({
            intake_ids: ['i1'],
            programme_ids: ['p1'],
            undecided_intake_ids: ['i1'],
        });
        expect(undecidedValue('i1')).toBe(values[2]);
        expect(toIntakeFilter([], [intake])).toBeUndefined();
    });
});

describe('intakesToRollOver', () => {
    const intake = (id: string, closes_on: string | null, extra: Partial<Intake> = {}): Intake =>
        ({
            id,
            name: id,
            status: 'ACTIVE',
            sub_org_id: null,
            opens_on: null,
            closes_on,
            programmes: [],
            lead_lists: [],
            ...extra,
        }) as unknown as Intake;

    it('asks for the closed intake that nothing follows', () => {
        const list = [intake('2026', '2026-03-31'), intake('2025', '2025-03-31')];
        expect(intakesToRollOver(list, '2026-12-12').map((i) => i.id)).toEqual(['2026']);
    });
    it('asks for nothing while an intake is still open, has no end, or is archived', () => {
        expect(
            intakesToRollOver([intake('a', '2026-03-31'), intake('b', '2027-03-31')], '2026-12-12')
        ).toEqual([]);
        expect(
            intakesToRollOver([intake('a', '2026-03-31'), intake('b', null)], '2026-12-12')
        ).toEqual([]);
        expect(
            intakesToRollOver([intake('a', '2026-03-31', { status: 'ARCHIVED' })], '2026-12-12')
        ).toEqual([]);
        expect(intakesToRollOver([intake('a', '2026-12-12')], '2026-12-12')).toEqual([]);
    });
    it('looks at each centre on its own', () => {
        const list = [
            intake('head', '2027-03-31'),
            intake('jaipur', '2026-03-31', { sub_org_id: 'j' }),
        ];
        expect(intakesToRollOver(list, '2026-12-12').map((i) => i.id)).toEqual(['jaipur']);
    });
});
