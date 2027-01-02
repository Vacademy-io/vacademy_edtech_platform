import { createLazyFileRoute, Navigate } from '@tanstack/react-router';

/** Intakes live under Admissions now; old links and bookmarks land on that tab. */
export const Route = createLazyFileRoute('/admissions/intakes/')({
    component: () => <Navigate to="/audience-manager/onboarding" search={{ tab: 'intakes' }} replace />,
});
