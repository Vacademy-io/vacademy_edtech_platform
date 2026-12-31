import { useCallback, useSyncExternalStore } from 'react';
import { useQueryClient, type InfiniteData } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { CHART } from '@/components/design-system/charts/chart-kit';
import { SplitBar } from '@/components/design-system/split-bar';
import { boardColumnId } from '@/components/shared/leads/lead-status-board-column';
import { formatCount, formatPercent } from '@/lib/formatters';

interface BoardStatus {
    status_key: string;
    label: string;
    /** Picked by the institute; empty for leads without a status. */
    color?: string;
}

/**
 * One line above the board that adds up its own column totals (read from the columns' query
 * cache, no extra request), so it always matches the board and its filters. The board is wider
 * than any screen: each name in the line goes to its column.
 */
export function LeadBoardEnhancedStrip({
    statuses,
    scopeId,
    basePayload,
}: {
    statuses: BoardStatus[];
    scopeId: string;
    basePayload: unknown;
}) {
    const { t } = useTranslation('crmPages');
    const qc = useQueryClient();
    const baseKey = JSON.stringify(basePayload);

    const subscribe = useCallback((cb: () => void) => qc.getQueryCache().subscribe(cb), [qc]);
    const snapshot = useCallback(() => {
        const totals = statuses.map((s) => {
            const hit = qc
                .getQueriesData<InfiniteData<{ totalElements?: number }>>({
                    queryKey: ['lead-board', 'lead-board', scopeId, baseKey, s.status_key],
                })
                .find(([, d]) => d?.pages?.[0]?.totalElements != null);
            return hit?.[1]?.pages?.[0]?.totalElements ?? -1;
        });
        return totals.join(',');
    }, [qc, statuses, scopeId, baseKey]);
    const raw = useSyncExternalStore(subscribe, snapshot, snapshot);
    const totals = raw.split(',').map(Number);
    const known = totals.filter((n) => n >= 0);
    if (known.length === 0) return null;
    const sum = known.reduce((a, b) => a + b, 0);
    const rows = statuses
        .map((s, i) => ({ ...s, n: totals[i] ?? -1, color: s.color || CHART.previous }))
        .filter((r) => r.n >= 0);
    const biggest = [...rows].sort((a, b) => b.n - a.n)[0];

    const goTo = (statusKey: string) =>
        document
            .getElementById(boardColumnId(statusKey))
            ?.scrollIntoView({ behavior: 'smooth', inline: 'start', block: 'nearest' });

    return (
        <div className="mb-3 space-y-2.5">
            <div className="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1">
                <p className="text-body font-semibold text-neutral-900">
                    {t('leadBoard.total', { total: formatCount(sum) })}
                </p>
                {biggest && sum > 0 && (
                    <p className="text-body text-neutral-600">
                        {t('leadBoard.biggest', {
                            name: biggest.label,
                            share: formatPercent(biggest.n / sum),
                        })}
                    </p>
                )}
            </div>
            <SplitBar
                className="h-1.5"
                label={t('leadBoard.caption')}
                parts={rows.map((r) => ({
                    key: r.status_key,
                    label: `${r.label}: ${r.n}`,
                    value: r.n,
                    color: r.color,
                }))}
            />
            <div className="-ms-2 flex flex-wrap">
                {rows
                    .filter((r) => r.n > 0)
                    .map((r) => (
                        <button
                            key={r.status_key}
                            type="button"
                            onClick={() => goTo(r.status_key)}
                            className="flex h-7 items-center gap-1.5 rounded-md px-2 text-caption text-neutral-600 hover:bg-neutral-100 hover:text-neutral-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                        >
                            <span
                                aria-hidden
                                className="size-2 rounded-full"
                                style={{ backgroundColor: r.color }} // design-lint-ignore: the institute's own status colour
                            />
                            {r.label}
                            <span className="font-medium tabular-nums text-neutral-900">
                                {formatCount(r.n)}
                            </span>
                        </button>
                    ))}
            </div>
        </div>
    );
}
