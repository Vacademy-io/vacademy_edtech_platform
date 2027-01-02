import { describe, expect, it } from 'vitest';
import {
    detectInterestColumns,
    matchCourses,
    resolveRowInterest,
    type ImportIntake,
} from './import-interest';

const intake: ImportIntake = {
    id: 'i1',
    name: '2027-28 admissions',
    programmes: [
        { id: 'p1', package_name: 'JEE Main + Advanced', level_name: 'Class 11' },
        { id: 'p2', package_name: 'JEE Main + Advanced', level_name: 'Class 12' },
        { id: 'p3', package_name: 'NEET', level_name: 'DEFAULT' },
    ],
};
const other: ImportIntake = {
    id: 'i2',
    name: '2028-29 admissions',
    programmes: [{ id: 'q1', package_name: 'NEET', level_name: null }],
};
const file = { intakeId: 'i1', programmeIds: ['p3'] };

describe('detectInterestColumns', () => {
    it('finds the session and course columns by their usual names', () => {
        expect(detectInterestColumns(['Full Name', 'Academic Year', 'Interested in'])).toEqual({
            intakeHeader: 'Academic Year',
            courseHeader: 'Interested in',
        });
    });
    it('leaves a column that already answers one of the list questions', () => {
        expect(detectInterestColumns(['Name', 'Class'], ['Class'])).toEqual({
            intakeHeader: null,
            courseHeader: null,
        });
    });
});

describe('matchCourses', () => {
    it('matches whatever the punctuation and case', () => {
        expect(matchCourses(intake, 'jee main + advanced - class 11')).toEqual(['p1']);
        expect(matchCourses(intake, ' neet ')).toEqual(['p3']);
    });
    it('does not guess between two levels of one course', () => {
        expect(matchCourses(intake, 'JEE Main + Advanced')).toEqual([]);
    });
    it('keeps several in the order written', () => {
        expect(matchCourses(intake, 'NEET; JEE Main + Advanced Class 12 | NEET')).toEqual([
            'p3',
            'p2',
        ]);
    });
});

describe('resolveRowInterest', () => {
    const cols = { intakeHeader: 'Session', courseHeader: 'Course' };
    it('gives every row the choice for the file when there are no columns', () => {
        expect(
            resolveRowInterest({}, { intakeHeader: null, courseHeader: null }, file, [intake])
        ).toEqual(file);
    });
    it('takes the course from the row', () => {
        expect(
            resolveRowInterest({ Course: 'NEET' }, cols, { intakeId: 'i1', programmeIds: [] }, [
                intake,
            ])
        ).toEqual({
            intakeId: 'i1',
            programmeIds: ['p3'],
        });
    });
    it('leaves a row with an empty or unknown course without a session', () => {
        expect(resolveRowInterest({ Course: '' }, cols, file, [intake]).intakeId).toBe('');
        expect(resolveRowInterest({ Course: 'Astrology' }, cols, file, [intake]).intakeId).toBe('');
    });
    it('lets the row name another intake, and drops one it does not know', () => {
        expect(
            resolveRowInterest({ Session: '2028-29 Admissions', Course: 'neet' }, cols, file, [
                intake,
                other,
            ])
        ).toEqual({
            intakeId: 'i2',
            programmeIds: ['q1'],
        });
        expect(
            resolveRowInterest({ Session: '1999', Course: 'NEET' }, cols, file, [intake, other])
                .intakeId
        ).toBe('');
    });
    it('does nothing when no intake is chosen or named', () => {
        expect(
            resolveRowInterest({ Course: 'NEET' }, cols, { intakeId: '', programmeIds: [] }, [
                intake,
            ]).intakeId
        ).toBe('');
    });
    it('keeps the courses chosen for the file only for that intake', () => {
        const onlyIntake = { intakeHeader: 'Session', courseHeader: null };
        expect(
            resolveRowInterest({ Session: '2028-29 admissions' }, onlyIntake, file, [intake, other])
        ).toEqual({
            intakeId: 'i2',
            programmeIds: [],
        });
    });
});
