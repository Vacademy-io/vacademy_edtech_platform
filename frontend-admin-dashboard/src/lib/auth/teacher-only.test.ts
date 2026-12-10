import { describe, expect, it } from 'vitest';
import { isTeacherOnlyRoles } from './teacher-only';

describe('isTeacherOnlyRoles', () => {
    it('is true for a teacher whose only staff role is TEACHER', () => {
        expect(isTeacherOnlyRoles(['TEACHER'])).toBe(true);
        expect(isTeacherOnlyRoles(['teacher'])).toBe(true);
    });

    it('ignores learner roles', () => {
        expect(isTeacherOnlyRoles(['TEACHER', 'STUDENT'])).toBe(true);
        expect(isTeacherOnlyRoles(['TEACHER', 'LEARNER', 'PARENT'])).toBe(true);
    });

    it('is false for an admin, even one who also holds TEACHER', () => {
        expect(isTeacherOnlyRoles(['ADMIN'])).toBe(false);
        expect(isTeacherOnlyRoles(['TEACHER', 'ADMIN'])).toBe(false);
    });

    it('is false for a teacher who also holds another staff role', () => {
        expect(isTeacherOnlyRoles(['TEACHER', 'COUNSELLOR'])).toBe(false);
        expect(isTeacherOnlyRoles(['TEACHER', 'CONTENT CREATOR'])).toBe(false);
        expect(isTeacherOnlyRoles(['TEACHER', 'Branch Head', 'STUDENT'])).toBe(false);
    });

    it('is false for roles without TEACHER, or no roles at all', () => {
        expect(isTeacherOnlyRoles(['COUNSELLOR'])).toBe(false);
        expect(isTeacherOnlyRoles(['STUDENT'])).toBe(false);
        expect(isTeacherOnlyRoles([])).toBe(false);
        expect(isTeacherOnlyRoles(undefined)).toBe(false);
        expect(isTeacherOnlyRoles(null)).toBe(false);
    });
});
