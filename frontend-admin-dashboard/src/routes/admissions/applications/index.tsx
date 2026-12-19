import { createFileRoute } from '@tanstack/react-router';

export interface ApplicationsSearch {
    intake?: string;
    course?: string;
    view?: 'merit';
}

const text = (value: unknown) => (typeof value === 'string' && value ? value : undefined);

export const Route = createFileRoute('/admissions/applications/')({
    validateSearch: (search: Record<string, unknown>): ApplicationsSearch => ({
        intake: text(search.intake),
        course: text(search.course),
        view: search.view === 'merit' ? 'merit' : undefined,
    }),
});
