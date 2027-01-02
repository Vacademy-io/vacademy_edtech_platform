import { describe, expect, it } from 'vitest';
import { looksLikeQuestion, tabSearchWords } from '@/lib/capabilities/search-keywords';
import { recordAccessFromRoutes } from './global-search-records';
import { isTypingTarget } from './global-search-store';

describe('global search', () => {
    it('sends questions to the assistant, keeps names and page words as searches', () => {
        expect(looksLikeQuestion('how do I add a batch')).toBe(true);
        expect(looksLikeQuestion('unpaid fees?')).toBe(true);
        expect(looksLikeQuestion('show leads from last week')).toBe(true);
        expect(looksLikeQuestion('Rahul Sharma')).toBe(false);
        expect(looksLikeQuestion('fees')).toBe(false);
        expect(looksLikeQuestion('9876543210')).toBe(false);
        expect(looksLikeQuestion('')).toBe(false);
    });

    it('finds pages by everyday words', () => {
        expect(tabSearchWords('fee-management')).toContain('fees');
        expect(tabSearchWords('communications')).toContain('whatsapp');
        expect(tabSearchWords('assessments-tests')).toContain('exam');
        expect(tabSearchWords('unknown-tab')).toBe('');
    });

    it('looks up only the records whose list page the role can open', () => {
        const teacher = recordAccessFromRoutes(['/study-library/courses', '/dashboard']);
        expect(teacher).toEqual({ learners: false, leads: false, courses: true, staff: false });
        const admin = recordAccessFromRoutes([
            '/manage-students/students-list',
            '/audience-manager/list',
            '/study-library/courses',
            '/manage-institute/teams',
        ]);
        expect(admin).toEqual({ learners: true, leads: true, courses: true, staff: true });
    });

    it('does not steal "/" while someone is typing', () => {
        expect(isTypingTarget(document.createElement('input'))).toBe(true);
        expect(isTypingTarget(document.createElement('textarea'))).toBe(true);
        expect(isTypingTarget(document.createElement('div'))).toBe(false);
        expect(isTypingTarget(null)).toBe(false);
    });
});
