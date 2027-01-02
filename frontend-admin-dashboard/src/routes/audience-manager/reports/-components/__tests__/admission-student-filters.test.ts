import { describe, expect, it } from 'vitest';
import type { AdmissionStudentRow } from '../../-services/get-admission-reports';
import { NO_FILTERS, NONE, filterStudents, optionsFor } from '../admission-student-filters';

const student = (over: Partial<AdmissionStudentRow>): AdmissionStudentRow => ({
    user_id: 'u',
    name: 'Asha Patil',
    phone: '919000000001',
    email: null,
    month: '2026-12',
    admission_date: '2026-12-04',
    courses: 'BB Glow',
    course_count: 1,
    main_course: 'BB Glow',
    course_tag: 'Doctor',
    source: 'Reference',
    campaign: 'Walk in',
    counsellor_id: 'c1',
    counsellor_name: 'Meera',
    field_value: 'Pune',
    fees: 100,
    paid: 40,
    due: 60,
    enrollment_number: '621003',
    status: 'ACTIVE',
    installments: 3,
    installments_pending: 2,
    next_due_date: '2027-01-04',
    ...over,
});

const rows = [
    student({ user_id: 'a' }),
    student({
        user_id: 'b',
        name: 'Ravi',
        phone: '918888888888',
        courses: 'BB Glow, PG Diploma',
        enrollment_number: '700111',
        installments: 1,
    }),
    student({
        user_id: 'c',
        name: 'Sana',
        phone: null,
        source: null,
        field_value: 'Mumbai',
        enrollment_number: null,
        installments: 6,
    }),
];
const ids = (over: Partial<typeof NO_FILTERS>) =>
    filterStudents(rows, { ...NO_FILTERS, ...over }).map((r) => r.user_id);

describe('admission student filters', () => {
    it('returns everyone when nothing is set', () => {
        expect(ids({})).toEqual(['a', 'b', 'c']);
    });

    it('searches name, enrolment number and a phone typed with spaces', () => {
        expect(ids({ search: 'ravi' })).toEqual(['b']);
        expect(ids({ search: '621003' })).toEqual(['a']);
        expect(ids({ search: '+91 90000 00001' })).toEqual(['a']);
    });

    it('matches any course of a package', () => {
        expect(ids({ lists: { courses: ['PG Diploma'] } })).toEqual(['b']);
        expect(optionsFor(rows, 'courses')).toEqual(['BB Glow', 'PG Diploma']);
    });

    it('offers and matches an empty value, listed last', () => {
        expect(optionsFor(rows, 'source')).toEqual(['Reference', NONE]);
        expect(ids({ lists: { source: [NONE] } })).toEqual(['c']);
    });

    it('combines filters and an instalment range', () => {
        expect(ids({ minInstallments: '2', maxInstallments: '6' })).toEqual(['a', 'c']);
        expect(ids({ minInstallments: '2', lists: { field_value: ['Pune'] } })).toEqual(['a']);
    });
});
