import { createFileRoute } from '@tanstack/react-router';

/**
 * A link can open a balances list already narrowed to some batches, e.g.
 * /manage-payments?scope=outstanding&batches=<id>,<id> — shared by staff, opened by the assistant.
 */
export interface ManagePaymentsSearch {
    scope?: 'due' | 'outstanding' | 'upcoming';
    /** Comma-separated batch (package session) ids. */
    batches?: string;
}

const SCOPES = ['due', 'outstanding', 'upcoming'] as const;

// Route definition only - component is lazy loaded from index.lazy.tsx
export const Route = createFileRoute('/manage-payments/')({
    validateSearch: (search: Record<string, unknown>): ManagePaymentsSearch => ({
        scope: SCOPES.find((s) => s === search.scope),
        batches:
            typeof search.batches === 'string' && /^[A-Za-z0-9,-]{1,2000}$/.test(search.batches)
                ? search.batches
                : undefined,
    }),
});
