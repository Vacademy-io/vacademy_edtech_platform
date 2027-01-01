import { describe, expect, it } from 'vitest';
import type { CoursePricing } from '../-services/course-pricing';
import { countViews, filterCourses } from './course-pricing';

const course = (course_name: string, over: Partial<CoursePricing> = {}): CoursePricing => ({
    course_id: course_name,
    course_name,
    batch_count: 1,
    learner_count: 0,
    open_links: 1,
    total_links: 1,
    types: ['ONE_TIME'],
    prices: [],
    checks: [],
    ...over,
});
const courses = [
    course('Early NEET JEE', { types: ['FREE', 'CPO'], checks: ['DEFAULT_IS_FREE'] }),
    course('Board Pass 12'),
    course('Doubt week', { types: ['FREE'] }),
    course('Crash course', { types: [], checks: ['NOBODY_CAN_JOIN'] }),
];

describe('course pricing list', () => {
    it('counts a course with both a free and a paid link under both', () => {
        expect(countViews(courses)).toEqual({ all: 4, paid: 2, free: 2, check: 2 });
    });

    it('filters by view and by every word of the search', () => {
        const names = (list: CoursePricing[]) => list.map((c) => c.course_name);
        expect(names(filterCourses(courses, 'check', ''))).toEqual([
            'Early NEET JEE',
            'Crash course',
        ]);
        expect(names(filterCourses(courses, 'all', ' jee  early '))).toEqual(['Early NEET JEE']);
        expect(filterCourses(courses, 'paid', 'doubt')).toEqual([]);
    });
});
