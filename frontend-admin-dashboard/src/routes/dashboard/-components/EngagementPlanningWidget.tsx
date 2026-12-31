import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Skeleton } from '@/components/ui/skeleton';
import { getPlanningCoverage } from '@/routes/engagement/-services/engagement-service';
import SourceErrorNotice from './SourceErrorNotice';
import { CardLink } from '@/components/design-system/card-link';
import { Highlights } from '@/components/design-system/highlights';
import { SectionCard } from '@/components/design-system/section-card';

/**
 * Daily engagement on the dashboard: which batches have no published tasks in the next
 * seven days, with a one-click way to plan each. Teachers see only the batches they
 * teach. Renders nothing for an institute with no active batches.
 */
export function EngagementPlanningWidget({ mine }: { mine: boolean }) {
    const { t } = useTranslation('engagement');
    const { data, isPending, isError, refetch } = useQuery({
        queryKey: ['engagement-planning-coverage', mine],
        queryFn: () => getPlanningCoverage(mine, 3),
        staleTime: 5 * 60_000,
        retry: 1,
    });

    if (!isPending && !isError && (data?.batchCount ?? 0) === 0) return null;
    const missing = data?.unplannedCount ?? 0;
    const attention = !isPending && !isError && missing > 0;

    if (!attention) {
        return (
            <Highlights
                items={[
                    {
                        key: 'coverage',
                        tone: 'neutral',
                        title: t('coverage.heading'),
                        text: isPending ? (
                            <Skeleton className="mt-1 h-3.5 w-64" />
                        ) : isError ? (
                            <SourceErrorNotice onRetry={() => void refetch()} />
                        ) : (
                            t('coverage.allPlanned')
                        ),
                    },
                ]}
            />
        );
    }

    return (
        <SectionCard
            title={t('coverage.heading')}
            description={t('coverage.missing', { count: missing, total: data?.batchCount ?? 0 })}
            actions={
                missing > (data?.unplanned.length ?? 0) && (
                    <CardLink href="/engagement">{t('coverage.seeAll')}</CardLink>
                )
            }
        >
            <ul className="-my-2 flex flex-col divide-y divide-neutral-100">
                {data?.unplanned.map((batch) => (
                    <li key={batch.packageSessionId} className="flex items-center gap-3 py-2">
                        <span
                            aria-hidden
                            className="h-4 w-1 shrink-0 -skew-x-12 rounded-full bg-warning-500"
                        />
                        <span className="min-w-0 flex-1 truncate text-body text-neutral-900">
                            {batch.label || t('list.unknownBatch')}
                            <span className="ms-2 text-caption text-neutral-500">
                                {t('coverage.learners', { count: batch.learnerCount })}
                            </span>
                        </span>
                        <CardLink href={`/engagement?packageSessionId=${batch.packageSessionId}`}>
                            {t('coverage.plan')}
                        </CardLink>
                    </li>
                ))}
            </ul>
        </SectionCard>
    );
}
