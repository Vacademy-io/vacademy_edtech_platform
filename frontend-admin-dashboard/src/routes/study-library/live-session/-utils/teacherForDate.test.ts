import { describe, expect, it } from 'vitest';
import { backToSeriesTeachers, buildTeacherChange } from './teacherForDate';

describe('buildTeacherChange', () => {
    it('sends the picked teachers, with the reason when there is one', () => {
        expect(buildTeacherChange(['a'], ['b'], '  on leave ')).toEqual({
            teacherUserIds: ['b'],
            reason: 'on leave',
        });
        expect(buildTeacherChange(['a'], ['b', 'c'], '')).toEqual({ teacherUserIds: ['b', 'c'] });
    });

    it('sends nothing when nobody is picked or the teachers did not change', () => {
        expect(buildTeacherChange(['a'], [], 'x')).toBeNull();
        expect(buildTeacherChange(['a', 'b'], ['b', 'a'], 'x')).toBeNull();
    });
});

describe('backToSeriesTeachers', () => {
    it('is an empty list, which the server reads as "the series\' own teachers"', () => {
        expect(backToSeriesTeachers()).toEqual({ teacherUserIds: [] });
    });
});
