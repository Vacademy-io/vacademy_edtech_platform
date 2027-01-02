import type { CoursePricing } from '../-services/course-pricing';

export type PricingView = 'all' | 'paid' | 'free' | 'check';

const isFree = (c: CoursePricing) => c.types.includes('FREE');

const MATCHES: Record<PricingView, (c: CoursePricing) => boolean> = {
    all: () => true,
    paid: (c) => c.types.some((type) => type !== 'FREE'),
    free: isFree,
    check: (c) => c.checks.length > 0,
};

export const countViews = (courses: CoursePricing[]): Record<PricingView, number> => ({
    all: courses.length,
    paid: courses.filter(MATCHES.paid).length,
    free: courses.filter(MATCHES.free).length,
    check: courses.filter(MATCHES.check).length,
});

/** Every word of the search must be in the course name, in any order. */
export const filterCourses = (
    courses: CoursePricing[],
    view: PricingView,
    search: string
): CoursePricing[] => {
    const words = search.toLowerCase().split(/\s+/).filter(Boolean);
    return courses.filter((c) => {
        const name = (c.course_name ?? '').toLowerCase();
        return MATCHES[view](c) && words.every((word) => name.includes(word));
    });
};
