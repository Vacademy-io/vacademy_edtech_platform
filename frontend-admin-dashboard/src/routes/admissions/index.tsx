import { createFileRoute, redirect } from '@tanstack/react-router';

export const Route = createFileRoute('/admissions/')({
    beforeLoad: () => {
        throw redirect({ to: '/audience-manager/onboarding', search: { tab: 'applications' } });
    },
});
