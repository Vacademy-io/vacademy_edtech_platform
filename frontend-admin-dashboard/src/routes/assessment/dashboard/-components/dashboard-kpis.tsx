import { useTranslation } from 'react-i18next';
import { Meter, type MeterTone } from '@/components/design-system/meter';
import { Stat, StatStrip, type StatDelta } from '@/components/design-system/stat-strip';
import { Skeleton } from '@/components/ui/skeleton';
import {
    formatCount,
    formatRate,
} from '@/routes/study-library/live-session/-utils/dashboard-format';
import {
    computeDelta,
    formatDeltaValue,
    type Delta,
    type DeltaKind,
} from '@/routes/study-library/live-session/-utils/dashboard-insights';
import type {
    AssessmentDailyPoint,
    AssessmentDashboardSummary,
} from '../-services/assessment-dashboard';

/** Six numbers as one surface: two rows of three on a laptop. */
const KPI_GRID = 'grid-cols-1 sm:grid-cols-2 xl:grid-cols-3';

interface KpiCardProps {
    label: string;
    value: string;
    detail: string;
    delta?: Delta | null;
    deltaKind?: DeltaKind;
    compareLabel?: string | null;
    /** The count is neither good nor bad (tests held). */
    neutralDelta?: boolean;
    /** More is worse (learners who skipped). */
    invertDelta?: boolean;
    spark?: Array<number | null>;
    /** Optional 0..1 meter under the value. */
    meter?: number | null;
    meterTone?: MeterTone;
}

function KpiCard({
    label,
    value,
    detail,
    delta,
    deltaKind = 'relative',
    compareLabel,
    neutralDelta,
    invertDelta,
    spark,
    meter,
    meterTone,
}: KpiCardProps) {
    const { t } = useTranslation('assessmentDashboard');
    const unit = deltaKind === 'rate' ? 'points' : deltaKind === 'relative' ? 'percent' : 'plain';
    const change: StatDelta | undefined =
        delta && compareLabel
            ? {
                  text: t(`delta.${unit}`, { v: formatDeltaValue(delta, deltaKind) }),
                  direction: delta.direction,
                  good: neutralDelta
                      ? undefined
                      : delta.direction === (invertDelta ? 'down' : 'up'),
                  title: t('delta.vs', { range: compareLabel }),
              }
            : undefined;
    return (
        <Stat label={label} value={value} hint={detail} delta={change} trend={spark}>
            {meter !== undefined && meter !== null && (
                <Meter value={meter} max={1} tone={meterTone} className="mt-3" />
            )}
        </Stat>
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
    learnersTerm,
}: {
    summary: AssessmentDashboardSummary;
    previous: AssessmentDashboardSummary | null | undefined;
    compareLabel: string | null;
    daily: AssessmentDailyPoint[];
    learnersTerm: string;
}) {
    const { t } = useTranslation('assessmentDashboard');
    const prev = previous ?? null;
    // Participation only compares when the previous period had closed tests.
    const comparable = prev && prev.closed_assessments > 0 ? prev : null;
    const backlog = summary.awaiting_evaluation + summary.awaiting_release;
    const learners = learnersTerm.toLowerCase();

    return (
        <StatStrip columns={3} className={KPI_GRID}>
            <KpiCard
                label={t('kpis.tests')}
                value={formatCount(summary.total_assessments)}
                detail={t('kpis.testsDetail', {
                    closed: summary.closed_assessments,
                    live: summary.live_assessments,
                    upcoming: summary.upcoming_assessments,
                    open: summary.open_assessments,
                })}
                delta={computeDelta(summary.total_assessments, prev?.total_assessments, 'relative')}
                deltaKind="relative"
                compareLabel={compareLabel}
                neutralDelta
                spark={daily.map((d) => d.assessments)}
            />
            <KpiCard
                label={t('kpis.participation')}
                value={formatRate(summary.participation_rate)}
                detail={
                    summary.expected_learners > 0
                        ? t('kpis.participationDetail', {
                              attempted: formatCount(summary.attempted_learners),
                              expected: formatCount(summary.expected_learners),
                              term: learners,
                          })
                        : t('kpis.noClosed')
                }
                delta={computeDelta(
                    summary.participation_rate,
                    comparable?.participation_rate,
                    'rate'
                )}
                deltaKind="rate"
                compareLabel={compareLabel}
                meter={summary.participation_rate}
                meterTone="success"
            />
            <KpiCard
                label={t('kpis.submissions')}
                value={formatCount(summary.submissions)}
                detail={t('kpis.submissionsDetail', {
                    n: formatCount(summary.unique_learners),
                    term: learners,
                })}
                delta={computeDelta(summary.submissions, prev?.submissions, 'relative')}
                deltaKind="relative"
                compareLabel={compareLabel}
                spark={daily.map((d) => d.submissions)}
            />
            <KpiCard
                label={t('kpis.avgScore')}
                value={formatRate(summary.avg_score)}
                detail={
                    summary.scored > 0
                        ? t('kpis.avgScoreDetail', {
                              n: formatCount(summary.scored),
                              top: formatRate(summary.highest_score),
                          })
                        : t('kpis.noScores')
                }
                delta={computeDelta(summary.avg_score, prev?.avg_score, 'rate')}
                deltaKind="rate"
                compareLabel={compareLabel}
                spark={daily.map((d) => d.avg_score)}
            />
            <KpiCard
                label={t('kpis.notAttempted')}
                value={formatCount(summary.not_attempted)}
                detail={
                    summary.expected_learners > 0
                        ? t('kpis.notAttemptedDetail', {
                              count: summary.closed_assessments,
                          })
                        : t('kpis.noClosed')
                }
                delta={computeDelta(summary.not_attempted, comparable?.not_attempted, 'relative')}
                deltaKind="relative"
                compareLabel={compareLabel}
                invertDelta
            />
            <KpiCard
                label={t('kpis.backlog')}
                value={formatCount(backlog)}
                detail={
                    backlog > 0
                        ? t('kpis.backlogDetail', {
                              evaluate: formatCount(summary.awaiting_evaluation),
                              release: formatCount(summary.awaiting_release),
                          })
                        : summary.submissions > 0
                          ? t('kpis.backlogClear')
                          : t('kpis.noSubmissions')
                }
                meter={summary.submissions > 0 ? summary.evaluated / summary.submissions : null}
                meterTone={backlog > 0 ? 'warning' : 'success'}
            />
        </StatStrip>
    );
}
