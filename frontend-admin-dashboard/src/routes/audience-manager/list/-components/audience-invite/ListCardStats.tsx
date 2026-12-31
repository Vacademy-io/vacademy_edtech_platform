import { useTranslation } from 'react-i18next';
import { useCrmDashboardBlocks } from '@/routes/dashboard/-services/use-crm-blocks';
import type { CrmListStatsRow } from '@/routes/dashboard/-services/crm-dashboard';
import { Sparkline } from '@/components/design-system/sparkline';
import { Skeleton } from '@/components/ui/skeleton';
import { formatCount, formatPercent } from '@/lib/formatters';
import { cn } from '@/lib/utils';
import { LEAD_LIST_BLOCKS } from '../lead-list-blocks';

/**
 * Lead List card numbers: leads with a 14-day line, new today, unassigned, overdue and
 * converted. One shared request for every card on the page.
 */
export function ListCardStats({ audienceId }: { audienceId: string }) {
    const { t } = useTranslation('crmPages');
    const { pick, isLoading } = useCrmDashboardBlocks(LEAD_LIST_BLOCKS);
    if (!audienceId) return null;
    if (isLoading) return <Skeleton className="h-11 rounded-md" />;
    const row = pick<{ rows: CrmListStatsRow[] }>('list_stats')?.rows.find(
        (r) => r.audience_id === audienceId
    );
    // No numbers for this list (refused, failed, or outside the caller's scope): show
    // nothing rather than a row of zeros.
    if (!row) return null;
    const figures: Array<{ key: string; value: number; tone?: string; beside?: string }> = [
        { key: 'leads', value: row.leads },
        { key: 'newToday', value: row.new_today },
        {
            key: 'unassigned',
            value: row.unassigned,
            tone: row.unassigned ? 'text-warning-700' : undefined,
        },
        { key: 'overdue', value: row.overdue, tone: row.overdue ? 'text-danger-600' : undefined },
        {
            key: 'converted',
            value: row.converted,
            beside: row.leads > 0 ? formatPercent(row.converted / row.leads) : undefined,
        },
    ];
    return (
        <dl className="grid grid-cols-3 gap-x-3 gap-y-3 sm:grid-cols-5">
            {figures.map((figure) => (
                <div key={figure.key} className="flex min-w-0 flex-col-reverse justify-end">
                    <dt className="text-caption text-neutral-600">
                        {t(`leadList.card.${figure.key}`)}
                    </dt>
                    <dd
                        className={cn(
                            'flex items-baseline gap-1.5 text-h3 tabular-nums',
                            figure.tone ?? 'text-neutral-900'
                        )}
                    >
                        {formatCount(figure.value)}
                        {figure.beside && (
                            <span className="text-caption font-normal text-neutral-600">
                                {figure.beside}
                            </span>
                        )}
                        {figure.key === 'leads' && (
                            <Sparkline values={row.daily} className="h-4 w-10 self-center" />
                        )}
                    </dd>
                </div>
            ))}
        </dl>
    );
}
