/**
 * Call Intelligence tab (Reports Center) — team + call analytics from the AI
 * analysis of call recordings. Shows headline quality KPIs, the outcome + lead-
 * sentiment mix, and a per-counsellor call-quality leaderboard. Scope is the
 * acting user's reporting line (backend resolves the team); the shell's date
 * range applies. Read-only, with the standard loading / empty / deploy-pending
 * states.
 */
import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { cn } from '@/lib/utils';
import { useGetUserBasicDetails } from '@/services/get_user_basic_details';
import {
    fetchCounsellorCallIntelligence,
    fetchTeamCallIntelligence,
    type CallIntelligenceAnalyticsDto,
} from '@/components/shared/leads/services/call-intelligence';
import { BreakdownBar, BreakdownCard, EmptyHint, ReportErrorState, ReportSection, ReportTabSkeleton, fmtNumber, type ReportTabProps } from './report-shared';
import { Stat, StatStrip, type StatTone } from '@/components/design-system/stat-strip';
import { Initials } from '@/components/design-system/initials';
import type { MeterTone } from '@/components/design-system/meter';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';

const toMillis = (d: string, endOfDay = false): number | undefined => {
    const t = new Date(endOfDay ? `${d}T23:59:59` : d).getTime();
    return Number.isNaN(t) ? undefined : t;
};

const fmtRating = (n?: number | null) => (n == null ? '—' : `${n.toFixed(1)}/10`);
const ratingTone = (n?: number | null): StatTone => {
    if (n == null) return 'neutral';
    if (n >= 7) return 'success';
    if (n >= 4) return 'warning';
    return 'danger';
};

/** Call-outcome enum → display label. */
function buildStatusLabel(t: TFunction): Record<string, string> {
    return {
        CONNECTED_POSITIVE: t('status.connectedPositive'),
        CONNECTED_NEUTRAL: t('status.connectedNeutral'),
        CONNECTED_NEGATIVE: t('status.connectedNegative'),
        CALLBACK_REQUESTED: t('status.callbackRequested'),
        NOT_INTERESTED: t('status.notInterested'),
        INFORMATION_ONLY: t('status.informationOnly'),
        NO_CLEAR_OUTCOME: t('status.noClearOutcome'),
        WRONG_NUMBER: t('status.wrongNumber'),
    };
}

/**
 * Sentiment enum → display label. Kept separate from SENTIMENT_TONE (colour only,
 * never user-facing) so that map never needs a translator.
 */
function buildSentimentLabel(t: TFunction): Record<string, string> {
    return {
        POSITIVE: t('sentiment.positive'),
        NEUTRAL: t('sentiment.neutral'),
        NEGATIVE: t('sentiment.negative'),
    };
}

const SENTIMENT_TONE: Record<string, MeterTone> = {
    POSITIVE: 'success',
    NEUTRAL: 'neutral',
    NEGATIVE: 'danger',
};

/** Fallback for a sentiment key this dashboard doesn't have a translation for yet. */
const cap = (s: string) => s.charAt(0) + s.slice(1).toLowerCase();

export default function CallIntelligenceTab({
    instituteId,
    fromDate,
    toDate,
    counsellorUserId,
}: ReportTabProps) {
    const { t } = useTranslation('audienceManagerCallIntelligenceTab');
    const from = toMillis(fromDate);
    const to = toMillis(toDate, true);

    // A counsellor picked in the shared filter narrows the report to their calls. The team
    // endpoint takes no team or counsellor, so that case reads the counsellor roll-up.
    const query = useQuery<CallIntelligenceAnalyticsDto>({
        queryKey: ['ci-report-team', instituteId, from, to, counsellorUserId ?? null],
        queryFn: () =>
            counsellorUserId
                ? fetchCounsellorCallIntelligence(counsellorUserId, from, to)
                : fetchTeamCallIntelligence(instituteId, from, to),
        enabled: !!instituteId,
        staleTime: 60 * 1000,
    });

    const data = query.data;
    const perCounsellor = useMemo(
        () =>
            (data?.perCounsellor ?? [])
                .slice()
                .sort(
                    (a, b) => (b.avgCallerSelfGoalRating ?? 0) - (a.avgCallerSelfGoalRating ?? 0)
                ),
        [data]
    );
    const ids = useMemo(() => perCounsellor.map((c) => c.counsellorUserId), [perCounsellor]);
    const { data: users } = useGetUserBasicDetails(ids);
    const nameById = useMemo(() => {
        const m = new Map<string, string>();
        (users ?? []).forEach((u) => u.id && u.name && m.set(u.id, u.name));
        return m;
    }, [users]);

    if (query.isLoading) return <ReportTabSkeleton />;
    if (query.isError)
        return <ReportErrorState error={query.error} onRetry={() => query.refetch()} />;
    if (!data || data.totalAnalyzed === 0) {
        return <EmptyHint message={t('emptyHint.noAnalyzedCalls')} />;
    }

    const statusTotal = Object.values(data.statusDistribution ?? {}).reduce((s, v) => s + v, 0);
    const sentimentTotal = Object.values(data.sentimentDistribution ?? {}).reduce(
        (s, v) => s + v,
        0
    );
    const positive = data.sentimentDistribution?.POSITIVE ?? 0;
    const positivePct = sentimentTotal > 0 ? Math.round((positive / sentimentTotal) * 100) : null;
    const statusLabel = buildStatusLabel(t);
    const sentimentLabel = buildSentimentLabel(t);

    return (
        <div className="flex flex-col gap-4">
            {/* KPI strip */}
            <StatStrip>
                <Stat label={t('kpi.callsAnalyzed.label')} value={fmtNumber(data.totalAnalyzed)} />
                <Stat
                    label={t('kpi.avgCallerRating.label')}
                    value={fmtRating(data.avgCallerSelfGoalRating)}
                    hint={t('kpi.avgCallerRating.sub')}
                    tone={ratingTone(data.avgCallerSelfGoalRating)}
                />
                <Stat
                    label={t('kpi.avgOutcomeRating.label')}
                    value={fmtRating(data.avgCallOutputRating)}
                    hint={t('kpi.avgOutcomeRating.sub')}
                    tone={ratingTone(data.avgCallOutputRating)}
                />
                <Stat
                    label={t('kpi.positiveSentiment.label')}
                    value={positivePct == null ? '—' : `${positivePct}%`}
                    hint={t('kpi.positiveSentiment.sub', { positive, count: sentimentTotal })}
                    tone={positivePct != null && positivePct >= 50 ? 'success' : 'neutral'}
                />
            </StatStrip>

            {/* Distributions */}
            <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
                <BreakdownCard title={t('breakdown.callOutcomesTitle')}>
                    {Object.entries(data.statusDistribution ?? {}).length === 0 ? (
                        <EmptyHint />
                    ) : (
                        Object.entries(data.statusDistribution)
                            .sort((a, b) => b[1] - a[1])
                            .map(([k, v]) => (
                                <BreakdownBar
                                    key={k}
                                    label={statusLabel[k] ?? k}
                                    count={v}
                                    total={statusTotal}
                                />
                            ))
                    )}
                </BreakdownCard>

                <BreakdownCard title={t('breakdown.leadSentimentTitle')}>
                    {Object.entries(data.sentimentDistribution ?? {}).length === 0 ? (
                        <EmptyHint />
                    ) : (
                        Object.entries(data.sentimentDistribution)
                            .sort((a, b) => b[1] - a[1])
                            .map(([k, v]) => (
                                <BreakdownBar
                                    key={k}
                                    label={sentimentLabel[k] ?? cap(k)}
                                    count={v}
                                    total={sentimentTotal}
                                    tone={SENTIMENT_TONE[k]}
                                />
                            ))
                    )}
                </BreakdownCard>
            </div>

            {/* Team leaderboard */}
            <ReportSection title={t('section.teamCallQualityTitle')}>
                {perCounsellor.length === 0 ? (
                    <EmptyHint message={t('emptyHint.noPerCounsellorData')} />
                ) : (
                    <Table flush>
                            <TableHeader>
                                <TableRow className="whitespace-nowrap">
                                    <TableHead>{t('table.counsellor')}</TableHead>
                                    <TableHead className="text-end">{t('table.calls')}</TableHead>
                                    <TableHead className="text-end">{t('table.avgCaller')}</TableHead>
                                    <TableHead className="text-end">{t('table.avgOutcome')}</TableHead>
                                </TableRow>
                            </TableHeader>
                            <TableBody>
                                {perCounsellor.map((c) => {
                                    const name =
                                        nameById.get(c.counsellorUserId) ?? c.counsellorUserId;
                                    return (
                                        <TableRow
                                            key={c.counsellorUserId}
                                        >
                                            <TableCell>
                                                <div className="flex items-center gap-2">
                                                    <Initials name={name} className="size-7" />
                                                    <span className="truncate text-neutral-800">
                                                        {name}
                                                    </span>
                                                </div>
                                            </TableCell>
                                            <TableCell className="text-end">
                                                {c.totalAnalyzed}
                                            </TableCell>
                                            <TableCell
                                                className={cn(
                                                    'text-end font-medium',
                                                    ratingTone(c.avgCallerSelfGoalRating) ===
                                                        'success'
                                                        ? 'text-success-700'
                                                        : ratingTone(c.avgCallerSelfGoalRating) ===
                                                            'warning'
                                                          ? 'text-warning-700'
                                                          : ratingTone(
                                                                  c.avgCallerSelfGoalRating
                                                              ) === 'danger'
                                                            ? 'text-danger-600'
                                                            : 'text-neutral-500'
                                                )}
                                            >
                                                {fmtRating(c.avgCallerSelfGoalRating)}
                                            </TableCell>
                                            <TableCell className="text-end">
                                                {fmtRating(c.avgCallOutputRating)}
                                            </TableCell>
                                        </TableRow>
                                    );
                                })}
                            </TableBody>
                        </Table>
                )}
            </ReportSection>
        </div>
    );
}
