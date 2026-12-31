import { Star } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { Meter } from '@/components/design-system/meter';
import { Stat, StatStrip, type StatDelta } from '@/components/design-system/stat-strip';
import { Skeleton } from '@/components/ui/skeleton';
import type { DashboardDailyPoint, DashboardSummary } from '../../-services/live-class-dashboard';
import {
    formatCount,
    formatDuration,
    formatRate,
    formatRating,
} from '../../-utils/dashboard-format';
import {
    computeDelta,
    formatDeltaValue,
    type Delta,
    type DeltaKind,
} from '../../-utils/dashboard-insights';

/** Six numbers as one surface: two rows of three on a laptop. */
const KPI_GRID = 'grid-cols-1 sm:grid-cols-2 xl:grid-cols-3';

interface KpiCardProps {
    label: string;
    value: string;
    detail: string;
    delta?: Delta | null;
    deltaKind?: DeltaKind;
    compareLabel?: string | null;
    /** More or fewer is neither good nor bad (e.g. how many classes ran). */
    neutralDelta?: boolean;
    spark?: Array<number | null>;
    /** Optional 0..1 meter under the value (share of the class stayed, etc.). */
    meter?: number | null;
    extra?: React.ReactNode;
}

function KpiCard({
    label,
    value,
    detail,
    delta,
    deltaKind = 'relative',
    compareLabel,
    neutralDelta,
    spark,
    meter,
    extra,
}: KpiCardProps) {
    const { t } = useTranslation('studyLibraryLiveClassDashboard');
    const unit = deltaKind === 'rate' ? 'points' : deltaKind === 'relative' ? 'percent' : 'plain';
    const change: StatDelta | undefined =
        delta && compareLabel
            ? {
                  text: t(`delta.${unit}`, { v: formatDeltaValue(delta, deltaKind) }),
                  direction: delta.direction,
                  good: neutralDelta ? undefined : delta.direction === 'up',
                  title: t('delta.vs', { range: compareLabel }),
              }
            : undefined;
    return (
        <Stat
            label={label}
            value={
                extra ? (
                    <span className="inline-flex items-center gap-2">
                        {value}
                        {extra}
                    </span>
                ) : (
                    value
                )
            }
            hint={detail}
            delta={change}
            trend={spark}
        >
            {meter !== undefined && meter !== null && (
                <Meter value={meter} max={1} className="mt-3" />
            )}
        </Stat>
    );
}

export function Stars({ rating, size = 14 }: { rating: number | null; size?: number }) {
    if (rating === null) return null;
    return (
        <span className="flex items-center gap-0.5" aria-hidden>
            {[1, 2, 3, 4, 5].map((i) => (
                <Star
                    key={i}
                    size={size}
                    weight={rating >= i - 0.25 ? 'fill' : rating >= i - 0.75 ? 'fill' : 'regular'}
                    className={rating >= i - 0.75 ? 'text-warning-500' : 'text-neutral-300'}
                />
            ))}
        </span>
    );
}

export function DashboardKpisSkeleton() {
    return <Skeleton className="h-56 rounded-xl" />;
}

export function DashboardKpis({
    summary,
    previous,
    compareLabel,
    daily,
    classesTerm,
}: {
    summary: DashboardSummary;
    previous: DashboardSummary | null | undefined;
    compareLabel: string | null;
    daily: DashboardDailyPoint[];
    classesTerm: string;
}) {
    const { t } = useTranslation('studyLibraryLiveClassDashboard');
    const units = { h: t('units.hourShort'), m: t('units.minuteShort') };
    const prev = previous ?? null;
    // Rates only compare when the previous period actually had finished classes.
    const comparable = prev && prev.completed_classes > 0 ? prev : null;
    const tracked = summary.engagement_tracked;

    return (
        <StatStrip columns={3} className={KPI_GRID}>
            <KpiCard
                label={t('kpis.classes', { term: classesTerm })}
                value={formatCount(summary.total_classes)}
                detail={t('kpis.classesDetail', {
                    completed: summary.completed_classes,
                    live: summary.live_classes,
                    upcoming: summary.upcoming_classes,
                })}
                delta={computeDelta(summary.total_classes, prev?.total_classes, 'relative')}
                deltaKind="relative"
                compareLabel={compareLabel}
                neutralDelta
                spark={daily.map((d) => d.classes)}
            />
            <KpiCard
                label={t('kpis.attendance')}
                value={formatRate(summary.attendance_rate)}
                detail={
                    summary.expected_learners > 0
                        ? t('kpis.attendanceDetail', {
                              present: formatCount(summary.present_in_audience),
                              expected: formatCount(summary.expected_learners),
                          })
                        : t('kpis.noCompleted')
                }
                delta={computeDelta(summary.attendance_rate, comparable?.attendance_rate, 'rate')}
                deltaKind="rate"
                compareLabel={compareLabel}
                spark={daily.map((d) => d.attendance_rate)}
            />
            <KpiCard
                label={t('kpis.avgJoined')}
                value={formatCount(summary.avg_joined_per_class)}
                detail={
                    summary.guests > 0
                        ? t('kpis.avgJoinedDetailGuests', {
                              joined: formatCount(summary.joined),
                              guests: formatCount(summary.guests),
                          })
                        : t('kpis.avgJoinedDetail', { joined: formatCount(summary.joined) })
                }
                delta={computeDelta(
                    summary.avg_joined_per_class,
                    comparable?.avg_joined_per_class,
                    'relative'
                )}
                deltaKind="relative"
                compareLabel={compareLabel}
                spark={daily.map((d) => (d.completed > 0 ? d.joined / d.completed : null))}
            />
            <KpiCard
                label={t('kpis.timeInClass')}
                value={formatDuration(summary.avg_attended_minutes, units)}
                detail={
                    summary.avg_attended_minutes !== null
                        ? t('kpis.timeInClassDetail', {
                              scheduled: formatDuration(summary.avg_scheduled_minutes, units),
                              rate: formatRate(summary.avg_stay_rate),
                          })
                        : t('kpis.noDurationData')
                }
                delta={computeDelta(
                    summary.avg_attended_minutes,
                    comparable?.avg_attended_minutes,
                    'relative'
                )}
                deltaKind="relative"
                compareLabel={compareLabel}
                meter={summary.avg_stay_rate}
            />
            <KpiCard
                label={t('kpis.engagement')}
                value={formatRate(summary.engagement_rate)}
                detail={
                    tracked > 0
                        ? t('kpis.engagementBreakdown', {
                              spoke: formatRate(summary.spoke_count / tracked),
                              chatted: formatRate(summary.chatted_count / tracked),
                          })
                        : t('kpis.engagementNotTracked')
                }
                delta={computeDelta(summary.engagement_rate, comparable?.engagement_rate, 'rate')}
                deltaKind="rate"
                compareLabel={compareLabel}
                meter={summary.engagement_rate}
            />
            <KpiCard
                label={t('kpis.rating')}
                value={formatRating(summary.avg_rating)}
                extra={<Stars rating={summary.avg_rating} />}
                detail={
                    summary.feedback_count > 0
                        ? t('kpis.ratingDetail', {
                              n: formatCount(summary.feedback_count),
                              rate: formatRate(summary.feedback_rate),
                          })
                        : t('kpis.noFeedback')
                }
                delta={computeDelta(summary.avg_rating, prev?.avg_rating, 'absolute')}
                deltaKind="absolute"
                compareLabel={compareLabel}
                spark={daily.map((d) => d.avg_rating)}
            />
        </StatStrip>
    );
}
