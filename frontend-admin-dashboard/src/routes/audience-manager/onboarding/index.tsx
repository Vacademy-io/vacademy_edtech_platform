import { createFileRoute } from '@tanstack/react-router';

export const ADMISSIONS_TABS = [
    'applications',
    'intakes',
    'flows',
    'departments',
    'electives',
    'todo',
    'dashboard',
] as const;
export type AdmissionsTab = (typeof ADMISSIONS_TABS)[number];

/** intake, course and view belong to the Applications tab. */
export interface AdmissionsSearch {
    tab?: AdmissionsTab;
    intake?: string;
    course?: string;
    view?: 'merit';
    /** Opens New process on the Steps tab with this template already chosen. */
    template?: 'school' | 'college' | 'coaching';
}

const text = (value: unknown) => (typeof value === 'string' && value ? value : undefined);

export const Route = createFileRoute('/audience-manager/onboarding/')({
    validateSearch: (search: Record<string, unknown>): AdmissionsSearch => ({
        tab: ADMISSIONS_TABS.find((tab) => tab === search.tab),
        intake: text(search.intake),
        course: text(search.course),
        view: search.view === 'merit' ? 'merit' : undefined,
        template: (['school', 'college', 'coaching'] as const).find((id) => id === search.template),
    }),
});
