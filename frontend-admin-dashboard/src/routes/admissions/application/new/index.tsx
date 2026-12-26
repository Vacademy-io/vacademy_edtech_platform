import { createFileRoute, redirect } from '@tanstack/react-router';

/** The older admissions page that lived here was removed (2026-12-16); old links land on Applications. */
export const Route = createFileRoute('/admissions/application/new/')({
    beforeLoad: () => {
        throw redirect({ to: '/admissions/applications' });
    },
});
