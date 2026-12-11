import { createLazyFileRoute, Navigate } from '@tanstack/react-router';

export const Route = createLazyFileRoute('/admissions/applications/')({
    component: ApplicationsRoute,
});

/** Applications live under Admissions now; old links and bookmarks land on that tab. */
function ApplicationsRoute() {
    const search = Route.useSearch();
    return (
        <Navigate
            to="/audience-manager/onboarding"
            search={{ ...search, tab: 'applications' }}
            replace
        />
    );
}
