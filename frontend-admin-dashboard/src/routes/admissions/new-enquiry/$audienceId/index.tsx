import { createFileRoute, redirect } from '@tanstack/react-router';

/** The older admissions page that lived here was removed (2026-12-16); old links land on the leads list. */
export const Route = createFileRoute('/admissions/new-enquiry/$audienceId/')({
    beforeLoad: () => {
        throw redirect({ to: '/audience-manager/recent-leads' });
    },
});
