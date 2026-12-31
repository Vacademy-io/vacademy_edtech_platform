/**
 * Reports Center — Overview tab.
 *
 * The original Lead Reports page content (KPI strip · status split · daily
 * trend · source/tier breakdowns), now scoped by the shell's shared filters
 * (date range + team + counsellor). The counsellor performance table moved
 * to its own Counsellors tab.
 *
 * Data: GET /v1/reports/leads/summary (read-only — purely visual aggregation).
 */
import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { useLeadTiers } from '@/hooks/use-lead-tiers';
import { PerLeadExports } from './per-lead-exports';
import { useTranslation } from 'react-i18next';
import { CaretDown, CaretRight } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import {
    hasHierarchy,
    rollUpByStage,
    useLeadStatuses,
    type LeadStatus,
} from '@/hooks/use-lead-statuses';
import { fetchLeadReportSummary } from '../-services/get-lead-reports';
import { LossReasonsCard } from './loss-reasons-card';
import {
    ALL_ACTIVE_VALUE,
    ALL_STATUSES_VALUE,
    CUSTOM_DATE_VALUE,
} from '../../recent-leads/-components/recent-leads-search';
import { BreakdownBar, BreakdownCard, EmptyHint, ReportErrorState, ReportTabSkeleton, fmtMinutes, fmtNumber, fmtPct, sourceDrillSearch, tierTone, type ReportTabProps, fmtDayShort } from './report-shared';
import { SectionCard } from '@/components/design-system/section-card';
import { SplitBar } from '@/components/design-system/split-bar';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { TrendChart, TrendLegend } from '@/components/design-system/charts/trend-chart';
import { codeToWords } from '@/lib/formatters';
import { nothingToDraw } from '@/components/design-system/charts/chart-kit';

/** Where every drill-through on this tab lands. */
const RECENT_LEADS_ROUTE = '/audience-manager/recent-leads' as const;
/** Status bucket for leads with no status at all — the leads list's own sentinel. */
const NO_STATUS_KEY = '__NO_STATUS__';

/** yyyy-MM-dd of the day before an ISO day (the report's window end is exclusive). */
function dayBefore(isoDay: string): string {
    const d = new Date(`${isoDay.slice(0, 10)}T00:00:00Z`);
    d.setUTCDate(d.getUTCDate() - 1);
    return d.toISOString().slice(0, 10);
}

export function OverviewTab({
    instituteId,
    fromDate,
    toDate,
    teamId,
    counsellorUserId,
    audienceId,
    subOrgIds,
}: ReportTabProps) {
    const { t } = useTranslation('audienceManagerOverviewTab');
    const navigate = useNavigate();
    // Tier labels + colours from the institute catalog (custom tiers included).
    const tierCatalog = useLeadTiers();
    const tierLabels: Record<string, string> = useMemo(
        () => Object.fromEntries(tierCatalog.tiers.map((tier) => [tier.tier_key, tier.label])),
        [tierCatalog.tiers]
    );
    // Status catalog incl. retired rows, so leads on a deleted sub-status still find their stage.
    const { statuses: statusCatalog } = useLeadStatuses({ includeInactive: true });

    const summaryQuery = useQuery({
        queryKey: [
            'lead-report-summary',
            instituteId,
            fromDate,
            toDate,
            teamId,
            counsellorUserId,
            audienceId,
            subOrgIds?.join(','),
        ],
        queryFn: () =>
            fetchLeadReportSummary(
                instituteId,
                fromDate,
                toDate,
                teamId,
                counsellorUserId,
                audienceId,
                subOrgIds
            ),
        enabled: !!instituteId,
        staleTime: 60_000,
        retry: false,
    });

    const summary = summaryQuery.data;
    const isLoading = summaryQuery.isLoading;

    /**
     * Recent Leads search for a drill-through: the window the report actually covered (resolved
     * server-side, so the default last-30-days applies too), the counsellor and campaign the
     * report is scoped to, and every status unless the drill picks one — so the list holds
     * exactly the leads the clicked number counted. When the report leaves out converted
     * leads (as All Leads does), the list does too: "All except Converted", plus the picked
     * status if any.
     */
    const drillSearch = ({
        status,
        ...extra
    }: {
        status?: string;
        source?: string;
        campaignType?: string;
        tier?: string;
    }) => ({
        status: summary?.excludes_converted
            ? [ALL_ACTIVE_VALUE, status].filter(Boolean).join(',')
            : status ?? ALL_STATUSES_VALUE,
        range: CUSTOM_DATE_VALUE,
        // Empty inputs would fail the route's yyyy-MM-dd schema — omit them instead.
        from: summary?.from_date ? summary.from_date.slice(0, 10) : fromDate || undefined,
        to: summary?.to_date ? dayBefore(summary.to_date) : toDate || undefined,
        // The list has no team filter, so a team scope travels as its counsellors.
        counsellor:
            counsellorUserId ||
            (summary?.scope_counsellor_ids?.length
                ? summary.scope_counsellor_ids.join(',')
                : undefined),
        audience: audienceId || undefined,
        ...extra,
    });

    const trendSeries = [
        { key: 'submitted', label: t('trend.submittedLegend') },
        { key: 'converted', label: t('trend.convertedLegend') },
    ] as const;

    if (isLoading) return <ReportTabSkeleton />;
    if (summaryQuery.isError) {
        return (
            <ReportErrorState error={summaryQuery.error} onRetry={() => summaryQuery.refetch()} />
        );
    }

    return (
        <div className="flex flex-col gap-6">
            {/* Per-lead TAT / SLA exports — only for institutes that turned them on. */}
            <PerLeadExports
                kinds={['tat', 'sla']}
                instituteId={instituteId}
                fromDate={fromDate}
                toDate={toDate}
                teamId={teamId}
                counsellorUserId={counsellorUserId}
                audienceId={audienceId}
            />
            {/* KPI cards */}
            <StatStrip>
                <Stat
                    label={t('kpi.totalLeads.label')}
                    value={fmtNumber(summary?.totals.total_leads)}
                    hint={
                        summary
                            ? t('kpi.totalLeads.sub', {
                                  active: summary.totals.active_leads,
                                  lost: summary.totals.lost_leads,
                              })
                            : undefined
                    }
                    loading={isLoading && !summary}
                    onClick={() =>
                        // Total = every status (incl. Converted unless the report
                        // leaves them out), so drillSearch sets the status filter to match.
                        navigate({ to: RECENT_LEADS_ROUTE, search: drillSearch({}) })
                    }
                />
                <Stat
                    label={t('kpi.conversionRate.label')}
                    value={fmtPct(summary?.totals.conversion_rate)}
                    hint={
                        summary
                            ? t('kpi.conversionRate.sub', {
                                  converted: summary.totals.converted_leads,
                                  total: summary.totals.total_leads,
                              })
                            : undefined
                    }
                    loading={isLoading && !summary}
                />
                <Stat
                    label={t('kpi.avgResponseTime.label')}
                    value={fmtMinutes(summary?.totals.avg_response_minutes)}
                    hint={
                        summary
                            ? [
                                  summary.totals.median_response_minutes != null
                                      ? t('kpi.avgResponseTime.median', {
                                            value: fmtMinutes(
                                                summary.totals.median_response_minutes
                                            ),
                                        })
                                      : null,
                                  t('kpi.avgResponseTime.sub', {
                                      count: summary.totals.responded_leads ?? 0,
                                  }),
                              ]
                                  .filter(Boolean)
                                  .join(' · ')
                            : undefined
                    }
                    loading={isLoading && !summary}
                />
                <Stat
                    label={t('kpi.tatMet.label')}
                    value={fmtPct(summary?.totals.tat_met_rate)}
                    hint={
                        summary?.totals.tat_met_count != null
                            ? t('kpi.tatMet.subCount', { count: summary.totals.tat_met_count })
                            : t('kpi.tatMet.subDisabled')
                    }
                    tone={summary?.totals.tat_met_rate == null ? 'neutral' : summary.totals.tat_met_rate >= 80 ? 'success' : summary.totals.tat_met_rate >= 50 ? 'warning' : 'danger'}
                    loading={isLoading && !summary}
                />
            </StatStrip>

            <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
                <SectionCard title={t('status.title')}>
                    {summary && summary.by_status.length > 0 ? (
                        <StatusSplit
                            data={summary.by_status.map((s) =>
                                s.status_key === NO_STATUS_KEY
                                    ? { ...s, label: t('status.noStatus') }
                                    : s
                            )}
                            total={summary.totals.total_leads}
                            catalog={statusCatalog}
                            onSelectStatus={(statusKey) =>
                                navigate({
                                    to: RECENT_LEADS_ROUTE,
                                    search: drillSearch({ status: statusKey }),
                                })
                            }
                        />
                    ) : (
                        <EmptyHint />
                    )}
                </SectionCard>

                <SectionCard
                    title={t('trend.title')}
                    actions={
                        summary && !nothingToDraw(summary.trend_by_day, ['submitted', 'converted']) ? (
                            <TrendLegend series={trendSeries} />
                        ) : undefined
                    }
                    className="lg:col-span-2"
                    bodyClassName="flex flex-col justify-center"
                >
                    {summary && summary.trend_by_day.length > 0 ? (
                        <TrendChart
                            data={summary.trend_by_day}
                            x="date"
                            series={trendSeries}
                            formatX={fmtDayShort}
                            label={t('trend.ariaLabel')}
                            emptyText={t('trend.empty')}
                        />
                    ) : (
                        <EmptyHint />
                    )}
                </SectionCard>
            </div>

            {/* Source + Tier breakdowns */}
            <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
                <BreakdownCard title={t('breakdown.bySource')}>
                    {summary && summary.by_source.length > 0 ? (
                        summary.by_source.map((b) => (
                            <BreakdownBar
                                key={b.source_type}
                                label={codeToWords(b.source_type)}
                                count={b.total}
                                total={summary.totals.total_leads}
                                converted={b.converted}
                                onClick={() =>
                                    navigate({
                                        to: RECENT_LEADS_ROUTE,
                                        search: drillSearch(sourceDrillSearch(b)),
                                    })
                                }
                            />
                        ))
                    ) : (
                        <EmptyHint />
                    )}
                </BreakdownCard>
                <BreakdownCard title={t('breakdown.byTier')}>
                    {summary && summary.by_tier.length > 0 ? (
                        inTierOrder(summary.by_tier).map((b) => (
                            <BreakdownBar
                                key={b.tier}
                                label={
                                    tierLabels[b.tier] ??
                                    b.tier.charAt(0) + b.tier.slice(1).toLowerCase()
                                }
                                count={b.count}
                                total={summary.totals.total_leads}
                                colorHex={tierCatalog.byKey(b.tier)?.color}
                                tone={tierTone(b.tier)}
                                onClick={() =>
                                    navigate({
                                        to: RECENT_LEADS_ROUTE,
                                        search: drillSearch({ tier: b.tier }),
                                    })
                                }
                            />
                        ))
                    ) : (
                        <EmptyHint />
                    )}
                </BreakdownCard>
            </div>

            {/* Loss reasons — sub-statuses under Lost (or any stage), same filters as above. */}
            <LossReasonsCard
                instituteId={instituteId}
                fromDate={fromDate}
                toDate={toDate}
                teamId={teamId}
                counsellorUserId={counsellorUserId}
                audienceId={audienceId}
                onSelectStatus={(statusKey) =>
                    navigate({
                        to: RECENT_LEADS_ROUTE,
                        search: drillSearch({ status: statusKey }),
                    })
                }
            />
        </div>
    );
}

/** Hottest first; tiers the institute added come after the usual three. */
const TIER_ORDER = ['HOT', 'WARM', 'COLD'];
function inTierOrder<T extends { tier: string }>(tiers: T[]): T[] {
    const place = (tier: string) => {
        const i = TIER_ORDER.indexOf(tier);
        return i < 0 ? TIER_ORDER.length : i;
    };
    return [...tiers].sort((a, b) => place(a.tier) - place(b.tier));
}

// ── What the leads' statuses are ──────────────────────────────────────

interface StatusRow {
    status_key: string;
    label: string;
    color: string | null;
    count: number;
    /** Sub-status rows inside a stage (hierarchy only); drill keys are the sub-status keys. */
    children?: Array<{ status_key: string; label: string; color: string | null; count: number; drillable: boolean }>;
}

interface StatusSplitProps {
    data: StatusRow[];
    total: number;
    /** Status catalog; when it has stages with sub-statuses, the bar shows stages. */
    catalog?: LeadStatus[];
    /** Drill-through — legend rows navigate to the filtered Recent Leads list. */
    onSelectStatus?: (statusKey: string) => void;
}
/** Legend rows shown before "Show all": the biggest statuses. */
const LEGEND_COLLAPSED = 6;

function StatusSplit({ data: leafData, total, catalog, onSelectStatus }: StatusSplitProps) {
    const { t } = useTranslation('audienceManagerOverviewTab');
    const { t: tCrm } = useTranslation('crmDashboard');
    const [expanded, setExpanded] = useState(false);
    const [openStages, setOpenStages] = useState<Set<string>>(() => new Set());
    // Report rows are leaf counts; with a hierarchy the bar shows stages and the list
    // expands a stage into its sub-statuses. Without one, rows render exactly as returned.
    const data: StatusRow[] = useMemo(() => {
        if (!catalog || !hasHierarchy(catalog)) return leafData;
        return rollUpByStage(
            leafData,
            catalog,
            (r) => r.status_key,
            (r) => r.count
        ).map((stage) => {
            const own = stage.rows.find((r) => r.status_key === stage.key);
            const children: NonNullable<StatusRow['children']> = stage.children.map((c) => ({
                status_key: c.key,
                label: c.label,
                color: c.color ?? null,
                count: c.count,
                drillable: true,
            }));
            if (children.length > 0 && stage.direct > 0) {
                children.push({
                    status_key: stage.key,
                    label: t('status.noSubStatus', {
                        defaultValue: '{{stage}} (no sub-status)',
                        stage: stage.label,
                    }),
                    color: stage.color ?? null,
                    count: stage.direct,
                    // The stage key would also match its sub-statuses in the leads list.
                    drillable: false,
                });
            }
            return {
                status_key: stage.key,
                // Keys outside the catalog (e.g. No status) keep the label the report gave them.
                label: own && stage.label === stage.key ? own.label : stage.label,
                color: stage.color ?? own?.color ?? null,
                count: stage.total,
                children,
            };
        });
    }, [leafData, catalog, t]);
    const grouped = data.some((d) => (d.children?.length ?? 0) > 0);
    const toggleStage = (key: string) =>
        setOpenStages((prev) => {
            const next = new Set(prev);
            if (next.has(key)) next.delete(key);
            else next.add(key);
            return next;
        });
    // Biggest first, so the collapsed legend shows what most leads are in.
    const legend = useMemo(() => [...data].sort((a, b) => b.count - a.count), [data]);
    const collapsible = legend.length > LEGEND_COLLAPSED;
    const shownLegend = collapsible && !expanded ? legend.slice(0, LEGEND_COLLAPSED) : legend;

    return (
        <div className="flex flex-col gap-3">
            <SplitBar
                parts={legend.map((d) => ({
                    key: d.status_key,
                    label: d.label,
                    value: d.count,
                    color: d.color,
                }))}
                label={t('status.title')}
            />
            <ul className="flex w-full min-w-0 flex-col gap-1">
                {shownLegend.map((d) => {
                    const pct = total > 0 ? (d.count / total) * 100 : 0;
                    const subRows = d.children ?? [];
                    if (subRows.length > 0) {
                        const open = openStages.has(d.status_key);
                        return (
                            <li key={d.status_key} className="flex flex-col">
                                <div className="flex items-center gap-0.5">
                                    <button
                                        type="button"
                                        onClick={() => toggleStage(d.status_key)}
                                        aria-expanded={open}
                                        aria-label={
                                            open
                                                ? t('status.collapseStage', {
                                                      defaultValue: 'Hide sub-statuses',
                                                  })
                                                : t('status.expandStage', {
                                                      defaultValue: 'Show sub-statuses',
                                                  })
                                        }
                                        className="flex size-6 shrink-0 items-center justify-center rounded-md text-neutral-400 hover:bg-neutral-100 hover:text-neutral-700"
                                    >
                                        {open ? <CaretDown size={12} /> : <CaretRight size={12} />}
                                    </button>
                                    <LegendRow
                                        label={d.label}
                                        color={d.color}
                                        count={d.count}
                                        pct={pct}
                                        onClick={
                                            onSelectStatus
                                                ? () => onSelectStatus(d.status_key)
                                                : undefined
                                        }
                                    />
                                </div>
                                {open && (
                                    <ul className="ms-6 flex flex-col border-s border-neutral-100 ps-2">
                                        {subRows.map((c) => (
                                            <li key={`${c.status_key}-${c.drillable}`}>
                                                <LegendRow
                                                    label={c.label}
                                                    color={c.color}
                                                    count={c.count}
                                                    pct={total > 0 ? (c.count / total) * 100 : 0}
                                                    muted
                                                    onClick={
                                                        onSelectStatus && c.drillable
                                                            ? () => onSelectStatus(c.status_key)
                                                            : undefined
                                                    }
                                                />
                                            </li>
                                        ))}
                                    </ul>
                                )}
                            </li>
                        );
                    }
                    if (grouped) {
                        // Stage without sub-statuses: spacer keeps it aligned with expandable rows.
                        return (
                            <li key={d.status_key} className="flex items-center gap-0.5">
                                <span className="size-6 shrink-0" aria-hidden="true" />
                                <LegendRow
                                    label={d.label}
                                    color={d.color}
                                    count={d.count}
                                    pct={pct}
                                    onClick={
                                        onSelectStatus ? () => onSelectStatus(d.status_key) : undefined
                                    }
                                />
                            </li>
                        );
                    }
                    return (
                        <li key={d.status_key} className="flex">
                            <LegendRow
                                label={d.label}
                                color={d.color}
                                count={d.count}
                                pct={pct}
                                onClick={
                                    onSelectStatus ? () => onSelectStatus(d.status_key) : undefined
                                }
                            />
                        </li>
                    );
                })}
            </ul>
            {collapsible && (
                <button
                    type="button"
                    onClick={() => setExpanded((v) => !v)}
                    className="self-start text-caption font-medium text-primary-600 hover:underline"
                >
                    {expanded
                        ? tCrm('pipeline.showLess')
                        : tCrm('pipeline.showAll', { count: legend.length })}
                </button>
            )}
        </div>
    );
}

/** One legend line inside a stage group (stage header or sub-status row). */
function LegendRow({
    label,
    color,
    count,
    pct,
    muted,
    onClick,
}: {
    label: string;
    color: string | null;
    count: number;
    pct: number;
    muted?: boolean;
    onClick?: () => void;
}) {
    return (
        <button
            type="button"
            onClick={onClick}
            disabled={!onClick}
            className={cn(
                'group flex min-w-0 flex-1 items-center justify-between gap-3 rounded-md px-1.5 py-1 text-start text-sm',
                onClick && 'cursor-pointer hover:bg-neutral-50'
            )}
        >
            <div className="flex min-w-0 items-center gap-2">
                {/* Catalog colour from API — isolated dynamic style. */}
                <span
                    className={cn('h-3 shrink-0 rounded-full bg-neutral-300', muted ? 'w-0.5' : 'w-1')}
                    style={{ backgroundColor: color ?? undefined }}
                />
                <span
                    className={cn('truncate', muted ? 'text-neutral-600' : 'text-neutral-700')}
                    title={label}
                >
                    {label}
                </span>
            </div>
            <div className="flex items-baseline gap-2">
                <span
                    className={cn(
                        'tabular-nums',
                        muted ? 'text-neutral-700' : 'font-semibold text-neutral-900'
                    )}
                >
                    {fmtNumber(count)}
                </span>
                <span className="w-10 text-end text-caption tabular-nums text-neutral-500">
                    {pct.toFixed(1)}%
                </span>
                {onClick ? (
                    <CaretRight
                        size={12}
                        className="self-center text-neutral-300 transition-colors group-hover:text-neutral-500"
                    />
                ) : (
                    <span className="w-3" aria-hidden="true" />
                )}
            </div>
        </button>
    );
}
