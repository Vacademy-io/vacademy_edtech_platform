import { useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { CaretDown } from '@phosphor-icons/react';
import {
    Area,
    ComposedChart,
    CartesianGrid,
    Line,
    ResponsiveContainer,
    Tooltip,
    XAxis,
    YAxis,
} from 'recharts';
import { BarRow } from '@/components/design-system/bar-row';
import {
    CHART,
    ChartLegend,
    ChartTooltip,
    chartActiveDot,
    chartAxis,
    chartColor,
    chartGrid,
    axisWidthFor,
    chartMargin,
    nothingToDraw,
} from '@/components/design-system/charts/chart-kit';
import { EmptyState } from '@/components/design-system/empty-state';
import { Highlights } from '@/components/design-system/highlights';
import { HrefLink } from '@/components/design-system/href-link';
import { Initials } from '@/components/design-system/initials';
import { Meter as HouseMeter, type MeterTone } from '@/components/design-system/meter';
import { CardLink } from '@/components/design-system/card-link';
import { SectionCard } from '@/components/design-system/section-card';
import {
    DeltaText,
    percentDelta,
    Stat,
    statColumns,
    StatStrip,
    type StatProps,
} from '@/components/design-system/stat-strip';
import { MyTable, type TableData } from '@/components/design-system/table';
import { formatDay, formatDayRange } from '@/lib/formatters';
import { cn } from '@/lib/utils';
import type { ColumnDef } from '@tanstack/react-table';
import { EmptyChart } from '@/routes/study-library/live-session/-components/dashboard/dashboard-charts';
import type {
    CrmCallsBlock,
    CrmCounsellorRow,
    CrmFollowupsBlock,
    CrmListRow,
    CrmQualityBlock,
    CrmSourceRow,
    CrmSummaryBlock,
} from '../../-services/crm-dashboard';
import {
    AGE_BUCKETS,
    bestCallWindow,
    callsMatrix,
    formatMinutes,
    formatNumber,
    formatPercent,
    formatTalkTime,
    humanizeKey,
    pctChange,
    type CrmInsight,
    type CrmWindow,
    type PipelineStage,
    type PipelineStageGroup,
    toPipelineGroups,
} from '../../-utils/crm-dashboard';
import { hasHierarchy, rollUpByStage, useLeadStatuses } from '@/hooks/use-lead-statuses';

const NS = 'crmDashboard';

export type Tint = 'primary' | 'info' | 'success' | 'warning' | 'danger';

/** Leads list links take calendar days for a custom range. */
export const recentLeadsLink = (w: CrmWindow, extra: Record<string, string> = {}) => {
    // reassigned=0: these counts go by entry date, so the list they open must too.
    const q = new URLSearchParams({
        range: 'CUSTOM',
        from: w.fromDay,
        to: w.toDay,
        reassigned: '0',
        ...extra,
    });
    return `/audience-manager/recent-leads?${q.toString()}`;
};

// ─── small pieces ──────────────────────────────────────────────────────────

/** Link from a "path?query" href. */
export const CrmLink = HrefLink;

/** The change against the period before. */
export function DeltaChip({
    value,
    lowerIsBetter,
    title,
}: {
    value: number | null;
    lowerIsBetter?: boolean;
    title: string;
}) {
    const delta = percentDelta(value, { lowerIsBetter, title });
    return delta ? <DeltaText delta={delta} /> : null;
}

/** One row against the biggest in its list. */
export function Meter({ value, max, tone }: { value: number; max: number; tone: Tint }) {
    return <HouseMeter value={value} max={max} tone={tone === 'primary' ? 'brand' : tone} />;
}

/** "View all" beside a card's title. */
function UnavailableCard({ title }: { title: string }) {
    const { t } = useTranslation(NS);
    return (
        <SectionCard title={title}>
            <EmptyChart text={t('common.unavailable')} className="h-24" />
        </SectionCard>
    );
}

// ─── hero ──────────────────────────────────────────────────────────────────

const HERO_COLOR = {
    leads: CHART.brand,
    contacted: CHART.previous,
    converted: CHART.ink,
    previous: CHART.previous,
} as const;

const shortDay = (day: string) => formatDay(day, { short: true });

/**
 * The leads of the period: one big number, what became of them, and the days behind it.
 * `footer` is the row of numbers that belongs under it, on the same surface.
 */
export function CrmHero({
    summary,
    window,
    rangeDays,
    rangeControl,
    actions,
    showContacted = false,
    footer,
}: {
    summary: CrmSummaryBlock;
    window: CrmWindow;
    rangeDays: number;
    rangeControl: React.ReactNode;
    actions: React.ReactNode;
    /** Draw the "contacted" line (leads of that day already reached). */
    showContacted?: boolean;
    footer?: React.ReactNode;
}) {
    const { t } = useTranslation(NS);
    const growth = pctChange(summary.new_leads, summary.previous_new_leads);
    const rate = formatPercent(summary.converted, summary.new_leads);
    const hasPrevious = (summary.previous_daily_leads ?? []).length > 0;
    const data = useMemo(() => {
        const prev = summary.previous_daily_leads ?? [];
        const offset = prev.length - summary.daily.length;
        return summary.daily.map((d, i) => ({
            day: d.day,
            leads: d.leads,
            contacted: d.contacted ?? null,
            converted: d.converted,
            previous: prev.length ? prev[i + offset] ?? null : null,
        }));
    }, [summary]);
    // Four lines are hard to follow, so the earlier period gives way to "contacted".
    const series = (['leads', 'contacted', 'converted', 'previous'] as const).filter(
        (k) =>
            (k !== 'contacted' || showContacted) &&
            (k !== 'previous' || (hasPrevious && !showContacted))
    );
    const empty = nothingToDraw(data, series);

    return (
        <SectionCard
            title={t('hero.eyebrow', { days: rangeDays })}
            actions={rangeControl}
            // The strip at the foot runs to the edges.
            className="overflow-hidden"
            bodyClassName="p-0 md:px-0"
        >
            <div className="grid gap-x-8 gap-y-5 px-4 pb-4 pt-3 md:px-5 lg:grid-cols-12">
                <div className="flex min-w-0 flex-col lg:col-span-4">
                    <div className="flex flex-wrap items-baseline gap-x-2.5">
                        <span className="text-display text-neutral-900">
                            {formatNumber(summary.new_leads)}
                        </span>
                        <span className="text-body text-neutral-600">{t('hero.unit')}</span>
                        <DeltaChip value={growth} title={t('common.vsPrevious')} />
                    </div>
                    <p className="mt-1 text-body text-neutral-700">
                        {t('hero.sub', { converted: formatNumber(summary.converted), rate })}
                    </p>
                    {summary.previous_new_leads !== undefined && (
                        <p className="text-caption text-neutral-500">
                            {t('hero.compare', {
                                days: rangeDays,
                                total: formatNumber(summary.previous_new_leads),
                            })}
                        </p>
                    )}
                    {actions && (
                        <div className="mt-3 flex flex-wrap items-center gap-2 text-caption text-neutral-600">
                            {actions}
                        </div>
                    )}
                </div>
                <div className="min-w-0 lg:col-span-8">
                    <div className="h-36">
                        {empty ? (
                            <EmptyState compact title={t('common.noLeads')} className="h-full" />
                        ) : (
                        <ResponsiveContainer width="100%" height="100%">
                            <ComposedChart data={data} margin={{ ...chartMargin, left: 0 }}>
                                <CartesianGrid {...chartGrid} />
                                <XAxis
                                    dataKey="day"
                                    minTickGap={32}
                                    tickFormatter={shortDay}
                                    {...chartAxis}
                                />
                                <YAxis
                                    {...chartAxis}
                                    width={axisWidthFor(data, series, formatNumber)}
                                    tickCount={4}
                                    allowDecimals={false}
                                    tickFormatter={(value) => formatNumber(Number(value))}
                                />
                                <Tooltip
                                    cursor={{ stroke: CHART.previous }}
                                    content={
                                        <ChartTooltip
                                            names={{
                                                leads: t('hero.series.leads'),
                                                contacted: t('hero.series.contacted'),
                                                converted: t('hero.series.converted'),
                                                previous: t('hero.series.previous'),
                                            }}
                                            format={(v) => formatNumber(Number(v))}
                                            formatLabel={(day) => formatDay(day)}
                                        />
                                    }
                                />
                                {series.includes('previous') && (
                                    <Line
                                        isAnimationActive={false}
                                        type="linear"
                                        dataKey="previous"
                                        stroke={HERO_COLOR.previous}
                                        strokeWidth={1.5}
                                        dot={false}
                                        activeDot={false}
                                        connectNulls
                                    />
                                )}
                                <Area
                                    isAnimationActive={false}
                                    type="linear"
                                    dataKey="leads"
                                    stroke={HERO_COLOR.leads}
                                    strokeWidth={2}
                                    fill={HERO_COLOR.leads}
                                    fillOpacity={0.1}
                                    dot={false}
                                    activeDot={chartActiveDot(HERO_COLOR.leads)}
                                />
                                {showContacted && (
                                    <Line
                                        isAnimationActive={false}
                                        type="linear"
                                        dataKey="contacted"
                                        stroke={HERO_COLOR.contacted}
                                        strokeWidth={2}
                                        dot={false}
                                        activeDot={chartActiveDot(HERO_COLOR.contacted)}
                                        connectNulls
                                    />
                                )}
                                <Line
                                    isAnimationActive={false}
                                    type="linear"
                                    dataKey="converted"
                                    stroke={HERO_COLOR.converted}
                                    strokeWidth={2}
                                    dot={false}
                                    activeDot={chartActiveDot(HERO_COLOR.converted)}
                                />
                            </ComposedChart>
                        </ResponsiveContainer>
                        )}
                    </div>
                    <div className="mt-2 flex flex-wrap items-center justify-between gap-x-4 gap-y-1">
                        {!empty && (
                        <ChartLegend
                            items={series.map((k) => ({
                                key: k,
                                label: t(`hero.series.${k}`),
                                color: HERO_COLOR[k],
                            }))}
                        />
                        )}
                        <span className="ms-auto text-caption text-neutral-500">
                            {formatDayRange(window.fromDay, window.toDay)}
                        </span>
                    </div>
                </div>
            </div>
            {footer && <div className="border-t border-neutral-200">{footer}</div>}
        </SectionCard>
    );
}

// ─── today strip ───────────────────────────────────────────────────────────

/** What is waiting right now; each number opens its list. */
export function TodayStrip({
    followups,
    summary,
    calls,
    window,
}: {
    followups?: CrmFollowupsBlock;
    summary?: CrmSummaryBlock;
    calls?: CrmCallsBlock;
    window: CrmWindow;
}) {
    const { t } = useTranslation(NS);
    const items: Array<StatProps & { key: string }> = [];
    if (followups) {
        items.push({
            key: 'overdue',
            label: t('today.overdue'),
            tone: followups.overdue > 0 ? 'danger' : 'neutral',
            value: formatNumber(followups.overdue),
            hint: t('today.overdueDetail'),
            href: '/audience-manager/follow-ups?bucket=overdue',
        });
        items.push({
            key: 'dueToday',
            label: t('today.dueToday'),
            tone: followups.today > 0 ? 'warning' : 'neutral',
            value: formatNumber(followups.today),
            hint:
                followups.completed_today !== undefined
                    ? t('today.closedToday', { count: followups.completed_today })
                    : t('today.dueTodayDetail'),
            href: '/audience-manager/follow-ups?bucket=today',
        });
        items.push({
            key: 'upcoming',
            label: t('today.upcoming'),
            value: formatNumber(followups.upcoming),
            hint: t('today.upcomingDetail'),
            href: '/audience-manager/follow-ups?bucket=upcoming',
        });
    }
    if (summary) {
        items.push({
            key: 'notContacted',
            label: t('today.notContacted'),
            value: formatNumber(Math.max(0, summary.new_leads - summary.contacted)),
            hint: t('today.notContactedDetail', { days: shortDay(window.fromDay) }),
            href: recentLeadsLink(window),
        });
    }
    if (calls && !calls.restricted && calls.total !== undefined) {
        items.push({
            key: 'calls',
            label: t('today.calls'),
            value: formatNumber(calls.total),
            hint:
                calls.total > 0
                    ? t('today.callsDetail', {
                          rate: formatPercent(calls.connected ?? 0, calls.total, 0),
                      })
                    : undefined,
            href: '/audience-manager/call-log',
        });
    }
    if (items.length === 0) return null;
    return (
        <StatStrip columns={statColumns(items.length)}>
            {items.map(({ key, ...item }) => (
                <Stat key={key} {...item} />
            ))}
        </StatStrip>
    );
}

// ─── KPI row ───────────────────────────────────────────────────────────────

/**
 * The period's results. `joined`: drawn as the foot of the hero card, which already shows the
 * new leads; what is overdue stands in the strip above it.
 */
export function KpiRow({
    summary,
    followups,
    window,
    joined = false,
}: {
    summary?: CrmSummaryBlock;
    followups?: CrmFollowupsBlock;
    window: CrmWindow;
    joined?: boolean;
}) {
    const { t } = useTranslation(NS);
    const items: Array<StatProps & { key: string }> = [];
    if (summary) {
        const contactedShare = formatPercent(summary.contacted, summary.new_leads, 0);
        items.push(
            joined
                ? {
                      key: 'contacted',
                      label: t('hero.series.contacted'),
                      value: formatNumber(summary.contacted),
                      hint: t('kpi.convertedDetail', { rate: contactedShare }),
                      trend: summary.daily.map((d) => d.contacted ?? null),
                  }
                : {
                      key: 'newLeads',
                      label: t('kpi.newLeads'),
                      value: formatNumber(summary.new_leads),
                      delta: percentDelta(
                          pctChange(summary.new_leads, summary.previous_new_leads),
                          { title: t('common.vsPrevious') }
                      ),
                      hint: t('kpi.newLeadsDetail', {
                          perDay: formatNumber(
                              summary.new_leads / Math.max(1, summary.daily.length)
                          ),
                      }),
                      trend: summary.daily.map((d) => d.leads),
                      href: recentLeadsLink(window),
                  }
        );
        items.push({
            key: 'firstResponse',
            label: t('kpi.firstResponse'),
            value: formatMinutes(summary.median_first_response_minutes),
            hint: joined ? undefined : t('kpi.firstResponseDetail', { share: contactedShare }),
        });
        items.push({
            key: 'converted',
            label: t('kpi.converted'),
            value: formatNumber(summary.converted),
            delta: percentDelta(pctChange(summary.converted, summary.previous_converted), {
                title: t('common.vsPrevious'),
            }),
            hint: t('kpi.convertedDetail', {
                rate: formatPercent(summary.converted, summary.new_leads),
            }),
            trend: summary.daily.map((d) => d.converted),
            href: recentLeadsLink(window, { status: '__CONVERTED__' }),
        });
    }
    if (followups && !joined) {
        items.push({
            key: 'overdue',
            label: t('kpi.overdue'),
            tone: followups.overdue > 0 ? 'danger' : 'neutral',
            value: formatNumber(followups.overdue),
            hint: t('kpi.overdueDetail', { today: formatNumber(followups.today) }),
            href: '/audience-manager/follow-ups?bucket=overdue',
        });
    }
    if (items.length === 0) return null;
    return (
        <StatStrip columns={statColumns(items.length)} joined={joined}>
            {items.map(({ key, ...item }) => (
                <Stat key={key} {...item} />
            ))}
        </StatStrip>
    );
}

// ─── insights ──────────────────────────────────────────────────────────────

export function InsightsRow({ insights }: { insights: CrmInsight[] }) {
    const { t } = useTranslation(NS);
    return (
        <Highlights
            items={insights.map((x) => ({
                key: x.id,
                tone: x.tone,
                title: t(x.titleKey, x.values),
                text: t(x.textKey, x.values),
                href: x.link,
            }))}
        />
    );
}

// ─── pipeline + sources ────────────────────────────────────────────────────

/** Statuses shown before "Show all": the biggest ones, kept in pipeline order. */
const PIPELINE_COLLAPSED = 8;

export function PipelineCard({ stages, window }: { stages: PipelineStage[]; window: CrmWindow }) {
    const { t } = useTranslation(NS);
    const [expanded, setExpanded] = useState(false);
    const [openStages, setOpenStages] = useState<Set<string>>(() => new Set());
    // Catalog incl. retired rows, so leads on a deleted sub-status still land in their stage.
    const { statuses: catalog } = useLeadStatuses({ includeInactive: true });
    // With grouped statuses the pipeline reads by stage; each stage expands into its
    // sub-statuses. Without groups every row is its own stage, exactly as before.
    const rows: PipelineStageGroup[] = useMemo(
        () =>
            hasHierarchy(catalog)
                ? toPipelineGroups(
                      rollUpByStage(
                          stages,
                          catalog,
                          (s) => s.key,
                          (s) => s.count
                      )
                  )
                : stages.map((s) => ({ ...s, children: [], direct: s.count })),
        [stages, catalog]
    );
    // Empty statuses add rows and nothing to read, so they never show.
    const nonZero = useMemo(() => rows.filter((s) => s.count > 0), [rows]);
    const grouped = nonZero.some((s) => s.children.length > 0);
    const toggleStage = (key: string) =>
        setOpenStages((prev) => {
            const next = new Set(prev);
            if (next.has(key)) next.delete(key);
            else next.add(key);
            return next;
        });
    const collapsible = nonZero.length > PIPELINE_COLLAPSED;
    const shownStages = useMemo(() => {
        if (!collapsible || expanded) return nonZero;
        const top = new Set(
            [...nonZero]
                .sort((a, b) => b.count - a.count)
                .slice(0, PIPELINE_COLLAPSED)
                .map((s) => s.key)
        );
        return nonZero.filter((s) => top.has(s.key));
    }, [nonZero, collapsible, expanded]);
    const hidden = nonZero.filter((s) => !shownStages.includes(s));
    const hiddenLeads = hidden.reduce((sum, s) => sum + s.count, 0);
    const max = Math.max(1, ...nonZero.map((s) => s.count));
    return (
        <SectionCard title={t('pipeline.title')} description={t('pipeline.subtitle')}>
            {nonZero.length === 0 ? (
                <EmptyChart text={t('common.noLeads')} className="h-32" />
            ) : (
                <div>
                    {shownStages.map((s) => {
                        const open = openStages.has(s.key);
                        return (
                            <div key={s.key}>
                                <div className="flex items-center gap-1">
                                    <div className="min-w-0 flex-1">
                                        <BarRow
                                            label={s.label}
                                            value={s.count}
                                            max={max}
                                            href={recentLeadsLink(
                                                window,
                                                s.key === '__NO_STATUS__' ? {} : { status: s.key }
                                            )}
                                        />
                                    </div>
                                    {grouped && s.children.length === 0 && (
                                        <span className="size-6 shrink-0" aria-hidden="true" />
                                    )}
                                    {grouped && s.children.length > 0 && (
                                        <button
                                            type="button"
                                            onClick={() => toggleStage(s.key)}
                                            aria-expanded={open}
                                            aria-label={
                                                open
                                                    ? t('pipeline.hideSubStatuses', {
                                                          defaultValue: 'Hide sub-statuses',
                                                      })
                                                    : t('pipeline.showSubStatuses', {
                                                          defaultValue: 'Show sub-statuses',
                                                      })
                                            }
                                            className="flex size-6 shrink-0 items-center justify-center rounded-md text-neutral-500 hover:bg-neutral-100 hover:text-neutral-800"
                                        >
                                            <CaretDown
                                                size={14}
                                                className={cn(
                                                    'transition-transform',
                                                    open && 'rotate-180'
                                                )}
                                            />
                                        </button>
                                    )}
                                </div>
                                {open && (
                                    <div className="mb-1 me-7 ms-1 border-s border-neutral-200 ps-3">
                                        {s.children.map((c) => (
                                            <BarRow
                                                key={c.key}
                                                label={c.label}
                                                value={c.count}
                                                max={max}
                                                tone="neutral"
                                                href={recentLeadsLink(window, { status: c.key })}
                                                className="py-1"
                                            />
                                        ))}
                                        {s.direct > 0 && (
                                            <BarRow
                                                label={t('pipeline.noSubStatus', {
                                                    defaultValue: '{{stage}} (no sub-status)',
                                                    stage: s.label,
                                                })}
                                                value={s.direct}
                                                max={max}
                                                tone="neutral"
                                                className="py-1"
                                            />
                                        )}
                                    </div>
                                )}
                            </div>
                        );
                    })}
                    {collapsible && (
                        <div className="flex items-center justify-between gap-3 pt-2 text-caption text-neutral-500">
                            <span>
                                {expanded
                                    ? ''
                                    : t('pipeline.more', {
                                          count: hidden.length,
                                          leads: formatNumber(hiddenLeads),
                                      })}
                            </span>
                            <button
                                type="button"
                                onClick={() => setExpanded((v) => !v)}
                                className="shrink-0 font-medium text-primary-600 underline-offset-4 hover:underline"
                            >
                                {expanded
                                    ? t('pipeline.showLess')
                                    : t('pipeline.showAll', { count: nonZero.length })}
                            </button>
                        </div>
                    )}
                </div>
            )}
        </SectionCard>
    );
}

export function SourcesCard({ rows }: { rows: CrmSourceRow[] }) {
    const { t } = useTranslation(NS);
    const max = Math.max(1, ...rows.map((r) => r.leads));
    return (
        <SectionCard title={t('sources.title')} description={t('sources.subtitle')}>
            {rows.length === 0 ? (
                <EmptyChart text={t('common.noLeads')} className="h-32" />
            ) : (
                <div className="space-y-1.5">
                    {rows.map((r) => (
                        <BarRow
                            key={r.source}
                            stacked
                            label={humanizeKey(r.source)}
                            value={r.leads}
                            max={max}
                            part={r.converted}
                            hint={
                                r.converted > 0
                                    ? `${t('leaderboard.joined', { count: r.converted })} · ${formatPercent(r.converted, r.leads)}`
                                    : undefined
                            }
                        />
                    ))}
                </div>
            )}
        </SectionCard>
    );
}

// ─── follow-up health + needs attention ────────────────────────────────────

/** Whose follow-ups are late. The totals themselves are in the strip at the top of the page. */
export function FollowupHealthCard({ counsellors }: { counsellors: CrmCounsellorRow[] }) {
    const { t } = useTranslation(NS);
    const overdueRows = counsellors
        .filter((c) => c.overdue > 0)
        .sort((a, b) => b.overdue - a.overdue)
        .slice(0, 6);
    const max = Math.max(1, ...overdueRows.map((r) => r.overdue));
    return (
        <SectionCard title={t('followups.title')} description={t('followups.byCounsellor')}>
            {overdueRows.length === 0 ? (
                <EmptyChart text={t('attention.allClear')} className="h-24" />
            ) : (
                overdueRows.map((r) => (
                    <BarRow
                        key={r.owner_id}
                        label={r.name || '—'}
                        value={r.overdue}
                        max={max}
                        tone="danger"
                    />
                ))
            )}
        </SectionCard>
    );
}

export interface AttentionItem {
    key: string;
    tone: 'danger' | 'warning' | 'info';
    title: string;
    text: string;
    to: string;
    cta: string;
}

const ATTENTION_STROKE: Record<AttentionItem['tone'], string> = {
    danger: 'bg-danger-500',
    warning: 'bg-warning-500',
    info: 'bg-info-500',
};

export function AttentionCard({ items }: { items: AttentionItem[] }) {
    const { t } = useTranslation(NS);
    return (
        <SectionCard title={t('attention.title')} description={t('attention.subtitle')}>
            {items.length === 0 ? (
                <EmptyChart text={t('attention.allClear')} className="h-24" />
            ) : (
                <div className="-my-1 divide-y divide-neutral-100">
                    {items.map((it) => (
                        <div key={it.key} className="flex items-center gap-3 py-2.5">
                            <span
                                aria-hidden
                                className={cn(
                                    'h-4 w-1 shrink-0 -skew-x-12 rounded-full',
                                    ATTENTION_STROKE[it.tone]
                                )}
                            />
                            <span className="min-w-0 flex-1">
                                <span className="block truncate text-body font-semibold text-neutral-900">
                                    {it.title}
                                </span>
                                <span className="block truncate text-caption text-neutral-500">
                                    {it.text}
                                </span>
                            </span>
                            <CrmLink
                                href={it.to}
                                className="shrink-0 rounded-md border border-neutral-300 bg-card px-2.5 py-1 text-caption font-medium text-neutral-800 transition-colors hover:border-neutral-400 hover:bg-neutral-50"
                            >
                                {it.cta}
                            </CrmLink>
                        </div>
                    ))}
                </div>
            )}
        </SectionCard>
    );
}

// ─── counsellors ───────────────────────────────────────────────────────────

const asTableData = <T,>(rows: T[]): TableData<T> => ({
    content: rows,
    total_pages: 1,
    page_no: 0,
    page_size: rows.length,
    total_elements: rows.length,
    last: true,
});

export function CounsellorsCard({ rows }: { rows: CrmCounsellorRow[] }) {
    const { t } = useTranslation(NS);
    const columns = useMemo<ColumnDef<CrmCounsellorRow>[]>(
        () => [
            {
                id: 'name',
                header: t('counsellors.col.name'),
                size: 220,
                cell: ({ row }) => (
                    <span className="flex items-center gap-2">
                        <Initials name={row.original.name} className="size-7" />
                        <span className="truncate font-medium text-neutral-900">
                            {row.original.name || '—'}
                        </span>
                    </span>
                ),
            },
            {
                id: 'assigned',
                header: t('counsellors.col.assigned'),
                size: 110,
                cell: ({ row }) => (
                    <span className="tabular-nums">
                        {formatNumber(row.original.assigned)}
                        <span className="block text-neutral-500">
                            <span className="text-caption">
                                {t('counsellors.contacted', {
                                    share: formatPercent(
                                        row.original.contacted,
                                        row.original.assigned,
                                        0
                                    ),
                                })}
                            </span>
                        </span>
                    </span>
                ),
            },
            {
                id: 'converted',
                header: t('counsellors.col.converted'),
                size: 110,
                cell: ({ row }) => (
                    <span className="tabular-nums">
                        <span className="font-semibold text-neutral-900">
                            {formatNumber(row.original.converted)}
                        </span>
                        <span className="block text-neutral-500">
                            <span className="text-caption">
                                {formatPercent(row.original.converted, row.original.assigned)}
                            </span>
                        </span>
                    </span>
                ),
            },
            {
                id: 'firstResponse',
                header: t('counsellors.col.firstResponse'),
                size: 110,
                cell: ({ row }) => {
                    const m = row.original.median_minutes;
                    return (
                        <span
                            className={cn(
                                'tabular-nums',
                                m === null && 'text-neutral-500',
                                m !== null && m > 120 && 'text-danger-600',
                                m !== null && m > 45 && m <= 120 && 'text-warning-700'
                            )}
                        >
                            {formatMinutes(m)}
                        </span>
                    );
                },
            },
            {
                id: 'overdue',
                header: t('counsellors.col.overdue'),
                size: 90,
                cell: ({ row }) => (
                    <span
                        className={cn(
                            'font-semibold tabular-nums',
                            row.original.overdue > 0 ? 'text-danger-600' : 'text-neutral-500'
                        )}
                    >
                        {formatNumber(row.original.overdue)}
                    </span>
                ),
            },
        ],
        [t]
    );
    return (
        <SectionCard
            title={t('counsellors.title')}
            description={t('counsellors.subtitle')}
            actions={<CardLink href="/counsellors">{t('common.viewAll')}</CardLink>}
            flush
        >
            {rows.length === 0 ? (
                <EmptyChart text={t('counsellors.empty')} />
            ) : (
                <MyTable<CrmCounsellorRow>
                    data={asTableData(rows.slice(0, 12))}
                    columns={columns}
                    isLoading={false}
                    error={null}
                    currentPage={0}
                    enableColumnResizing={false}
                    enableColumnPinning={false}
                    scrollable
                />
            )}
        </SectionCard>
    );
}

export function LeaderboardCard({ rows }: { rows: CrmCounsellorRow[] }) {
    const { t } = useTranslation(NS);
    const top = rows
        .filter((r) => r.converted > 0)
        .sort((a, b) => b.converted - a.converted)
        .slice(0, 5);
    const max = Math.max(1, ...top.map((r) => r.converted));
    return (
        <SectionCard title={t('leaderboard.title')} description={t('leaderboard.subtitle')}>
            {top.length === 0 ? (
                <EmptyChart text={t('leaderboard.empty')} />
            ) : (
                <ol className="space-y-2.5">
                    {top.map((r, i) => (
                        <li key={r.owner_id} className="flex items-center gap-3">
                            <span className="w-4 shrink-0 text-body tabular-nums text-neutral-500">
                                {i + 1}
                            </span>
                            <Initials name={r.name} className="size-8" />
                            <BarRow
                                stacked
                                label={r.name || '—'}
                                value={r.converted}
                                max={max}
                                display={t('leaderboard.joined', { count: r.converted })}
                                className="min-w-0 flex-1 py-0"
                            />
                        </li>
                    ))}
                </ol>
            )}
        </SectionCard>
    );
}

// ─── calls ─────────────────────────────────────────────────────────────────

const HEAT = [
    'bg-neutral-100',
    'bg-primary-100',
    'bg-primary-200',
    'bg-primary-300',
    'bg-primary-400',
    'bg-primary-500',
];
const WEEKDAYS = ['mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'];

export function CallsCard({
    calls,
    hoursOnly = false,
}: {
    calls: CrmCallsBlock;
    /** Only when calls connect, for a page that already shows the numbers. */
    hoursOnly?: boolean;
}) {
    const { t } = useTranslation(NS);
    const matrix = useMemo(() => callsMatrix(calls), [calls]);
    const max = Math.max(1, ...matrix.flat());
    const best = bestCallWindow(matrix);
    if (calls.restricted) return <UnavailableCard title={t('calls.title')} />;
    const total = calls.total ?? 0;
    return (
        <SectionCard
            title={hoursOnly ? t('calls.hoursTitle') : t('calls.title')}
            description={hoursOnly ? t('calls.hoursSubtitle') : t('calls.subtitle')}
            actions={
                !hoursOnly && (
                    <CardLink href="/audience-manager/call-log">{t('common.viewAll')}</CardLink>
                )
            }
            flush
        >
            {!hoursOnly && (
                <StatStrip columns={3} compact className="grid-cols-3 border-b border-neutral-200">
                    <Stat label={t('calls.dials')} value={formatNumber(total)} />
                    <Stat
                        label={t('calls.connected')}
                        value={formatPercent(calls.connected ?? 0, total, 0)}
                    />
                    <Stat label={t('calls.talk')} value={formatTalkTime(calls.talk_seconds)} />
                </StatStrip>
            )}
            {total === 0 ? (
                <EmptyChart text={t('calls.empty')} className="h-32" />
            ) : (
                <div className="p-4 md:px-5">
                    <div className="overflow-x-auto">
                        <div className="min-w-96 space-y-1">
                            {matrix.map((row, d) => (
                                <div key={d} className="flex items-center gap-1">
                                    <span className="w-9 shrink-0 text-caption text-neutral-500">
                                        {t(`weekday.${WEEKDAYS[d]}`)}
                                    </span>
                                    {row.map((v, h) => (
                                        <span
                                            key={h}
                                            title={t('calls.cellTip', { count: v, hour: h })}
                                            className={cn(
                                                'h-4 flex-1 rounded-sm',
                                                HEAT[v === 0 ? 0 : Math.ceil((v / max) * 5)]
                                            )}
                                        />
                                    ))}
                                </div>
                            ))}
                        </div>
                    </div>
                    {best && (
                        <p className="mt-3 text-body text-neutral-700">
                            {t('calls.bestWindow', { from: best.from, to: best.to })}
                        </p>
                    )}
                </div>
            )}
        </SectionCard>
    );
}

// ─── lists / campaigns ─────────────────────────────────────────────────────

export function ListsCard({ rows }: { rows: CrmListRow[] }) {
    const { t } = useTranslation(NS);
    const columns = useMemo<ColumnDef<CrmListRow>[]>(
        () => [
            {
                id: 'name',
                header: t('lists.col.name'),
                size: 240,
                cell: ({ row }) => (
                    <span className="min-w-0">
                        <span className="block truncate font-medium text-neutral-900">
                            {row.original.name || '—'}
                        </span>
                        <span className="block text-neutral-500">
                            <span className="text-caption">
                                {humanizeKey(row.original.campaign_type)}
                            </span>
                        </span>
                    </span>
                ),
            },
            {
                id: 'leads',
                header: t('lists.col.leads'),
                size: 90,
                cell: ({ row }) => (
                    <span className="tabular-nums">{formatNumber(row.original.leads)}</span>
                ),
            },
            {
                id: 'contacted',
                header: t('lists.col.contacted'),
                size: 100,
                cell: ({ row }) => (
                    <span className="tabular-nums">
                        {formatPercent(row.original.contacted, row.original.leads, 0)}
                    </span>
                ),
            },
            {
                id: 'converted',
                header: t('lists.col.converted'),
                size: 110,
                cell: ({ row }) => (
                    <span className="tabular-nums">
                        <span className="font-semibold text-neutral-900">
                            {formatNumber(row.original.converted)}
                        </span>{' '}
                        <span className="text-neutral-500">
                            <span className="text-caption">
                                {formatPercent(row.original.converted, row.original.leads)}
                            </span>
                        </span>
                    </span>
                ),
            },
        ],
        [t]
    );
    return (
        <SectionCard
            title={t('lists.title')}
            description={t('lists.subtitle')}
            actions={<CardLink href="/audience-manager/list">{t('common.viewAll')}</CardLink>}
            flush
        >
            {rows.length === 0 ? (
                <EmptyChart text={t('common.noLeads')} />
            ) : (
                <MyTable<CrmListRow>
                    data={asTableData(rows)}
                    columns={columns}
                    isLoading={false}
                    error={null}
                    currentPage={0}
                    enableColumnResizing={false}
                    enableColumnPinning={false}
                    scrollable
                />
            )}
        </SectionCard>
    );
}

// ─── lead quality ──────────────────────────────────────────────────────────

/** Hot, warm and cold keep the colours people know them by; other tiers take the chart colours. */
const TIER_COLOR: Record<string, string> = {
    HOT: CHART.bad,
    WARM: CHART.warning,
    COLD: chartColor(0),
    NONE: CHART.other,
};
const tierColor = (key: string, index: number) => TIER_COLOR[key] ?? chartColor(index);

/** Only leads left alone for too long are bad news. */
const AGE_TONE: Record<string, MeterTone> = { D8_14: 'warning', D15_PLUS: 'danger' };

export function QualityCard({ block }: { block: CrmQualityBlock }) {
    const { t } = useTranslation(NS);
    const tierTotals = useMemo(() => {
        const m = new Map<string, number>();
        block.rows.forEach((r) => m.set(r.tier, (m.get(r.tier) ?? 0) + Number(r.n)));
        const order = [...block.tiers.map((x) => x.tier_key), 'HOT', 'WARM', 'COLD', 'NONE'];
        return [...m.entries()].sort((a, b) => {
            const ia = order.indexOf(a[0]);
            const ib = order.indexOf(b[0]);
            return (ia < 0 ? 99 : ia) - (ib < 0 ? 99 : ib);
        });
    }, [block]);
    const ageTotals = AGE_BUCKETS.map((a) => ({
        key: a,
        n: block.rows.filter((r) => r.age === a).reduce((s, r) => s + Number(r.n), 0),
    }));
    const total = tierTotals.reduce((s, [, n]) => s + n, 0);
    const maxAge = Math.max(1, ...ageTotals.map((a) => a.n));
    const label = (key: string) =>
        key === 'NONE'
            ? t('quality.notScored')
            : block.tiers.find((x) => x.tier_key === key)?.label || humanizeKey(key);
    return (
        <SectionCard title={t('quality.title')} description={t('quality.subtitle')}>
            {total === 0 ? (
                <EmptyChart text={t('common.noLeads')} className="h-32" />
            ) : (
                <>
                    <div className="flex h-2 gap-0.5 overflow-hidden rounded-full">
                        {tierTotals.map(([k, n], i) => (
                            <span
                                key={k}
                                title={`${label(k)}: ${formatNumber(n)}`}
                                className="h-full"
                                style={{
                                    width: `${(n / total) * 100}%`,
                                    backgroundColor: tierColor(k, i),
                                }} // design-lint-ignore: the share and the tier's colour are data
                            />
                        ))}
                    </div>
                    <ChartLegend
                        className="mt-2.5"
                        items={tierTotals.map(([k, n], i) => ({
                            key: k,
                            label: label(k),
                            color: tierColor(k, i),
                            value: formatNumber(n),
                        }))}
                    />
                    <p className="mb-1 mt-5 text-body font-semibold text-neutral-900">
                        {t('quality.ageTitle')}
                    </p>
                    {ageTotals.map((a) => (
                        <BarRow
                            key={a.key}
                            label={t(`quality.age.${a.key}`)}
                            value={a.n}
                            max={maxAge}
                            tone={AGE_TONE[a.key]}
                        />
                    ))}
                </>
            )}
        </SectionCard>
    );
}
