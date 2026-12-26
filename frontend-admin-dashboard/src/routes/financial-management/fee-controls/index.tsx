import { createFileRoute } from '@tanstack/react-router';

export type FeeControlsTabId = 'approvals' | 'refunds' | 'day-close';

/** The tab lives in the address so the fee pages can link straight to one. */
export interface FeeControlsSearch {
    tab?: FeeControlsTabId;
}

const TABS: readonly FeeControlsTabId[] = ['approvals', 'refunds', 'day-close'];

export const Route = createFileRoute('/financial-management/fee-controls/')({
    validateSearch: (search: Record<string, unknown>): FeeControlsSearch => ({
        tab: TABS.includes(search.tab as FeeControlsTabId)
            ? (search.tab as FeeControlsTabId)
            : undefined,
    }),
});
