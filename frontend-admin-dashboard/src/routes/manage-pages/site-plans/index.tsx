import { createFileRoute } from '@tanstack/react-router';

/** Manage Pages → Plot layouts: mark plots available or booked. `?plan=<id>` opens one layout. */
export const Route = createFileRoute('/manage-pages/site-plans/')({
    validateSearch: (search: Record<string, unknown>): { plan?: string } => ({
        plan: typeof search.plan === 'string' && search.plan ? search.plan : undefined,
    }),
    component: () => <div>Loading...</div>, // Will be overridden by lazy
});
