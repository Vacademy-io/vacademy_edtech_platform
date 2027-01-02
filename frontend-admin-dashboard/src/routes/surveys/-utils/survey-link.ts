import { getLearnerPortalUrl } from '@/lib/learner-portal-url';

/** The public link of a survey, on the institute's own learner domain. */
export const publicSurveyUrl = (
    slug: string | null | undefined,
    learnerPortalBaseUrl?: string | null
): string =>
    slug ? getLearnerPortalUrl(`/survey-response?s=${encodeURIComponent(slug)}`, learnerPortalBaseUrl) : '';
