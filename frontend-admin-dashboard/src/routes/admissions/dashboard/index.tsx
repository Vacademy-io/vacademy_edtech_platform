import { createFileRoute, redirect } from '@tanstack/react-router';

/** The older admissions page that lived here was removed (2026-12-16); old links land on Admissions. */
export const Route = createFileRoute('/admissions/dashboard/')({
    beforeLoad: () => {
        throw redirect({ to: '/audience-manager/onboarding' });
    },
});
