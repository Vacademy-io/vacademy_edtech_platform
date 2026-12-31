/**
 * Reports Center — Campaigns (UTM) tab.
 *
 * Answers the marketer's questions from the first-party campaign attribution
 * log (utm_attribution): how many PEOPLE each source / medium / campaign /
 * channel brought in over the window, how many of them are enrolled today,
 * what share of the window's leads carry any attribution at all, and the day
 * by day trend. Every breakdown row and campaign row drills through to Recent
 * Leads pre-filtered on that value, so a number is never a dead end.
 *
 * Data: GET /v1/utm/dashboard (services/utm-list-filters). Counts are of
 * distinct people, not touches — see the backend DTO for why.
 */
import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { CaretRight, Link as LinkIcon, Megaphone, Tag, Target } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { useUtmBuilderEnabled } from '@/hooks/use-utm-builder-enabled';
import {
    fetchUtmDashboard,
    utmDashboardQueryKey,
    type UtmDashboardBucket,
    type UtmDashboardCampaignRow,
    type UtmFilterDimension,
} from '@/services/utm-list-filters';
import { UTM_SEARCH_PARAM } from '../../recent-leads/-components/recent-leads-search';
import {
    BreakdownBar,
    BreakdownCard,
    EmptyHint,
    ExportWithColumnPickerButton,
    ReportErrorState,
    ReportSection,
    ReportTabSkeleton,
    SortableHeader,
    convRateClass,
    fmtNumber,
    fmtPct,
    type ReportTabProps,
    fmtDay,
    fmtDayShort,
} from './report-shared';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { EmptyState } from '@/components/design-system/empty-state';
import { TrendChart, TrendLegend } from '@/components/design-system/charts/trend-chart';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import { MyButton } from '@/components/design-system/button';

const RECENT_LEADS_ROUTE = '/audience-manager/recent-leads' as const;

/** Friendly labels for the capture surfaces (keys are API constants). */
const SOURCE_TYPE_LABEL_KEYS: Record<string, string> = {
    AUDIENCE: 'sourceTypes.audience',
    LIVE_SESSION: 'sourceTypes.liveSession',
    ASSESSMENT: 'sourceTypes.assessment',
    ENROLL_INVITE: 'sourceTypes.enrollInvite',
    PRODUCT_PAGE: 'sourceTypes.productPage',
    CATALOGUE: 'sourceTypes.catalogue',
    CUSTOM: 'sourceTypes.custom',
};

type SortKey = 'utm_campaign' | 'utm_source' | 'utm_medium' | 'people' | 'enrolled' | 'rate';

export function UtmTab({ instituteId, fromDate, toDate }: ReportTabProps) {
    const { t } = useTranslation('audienceManagerUtmTab');
    const { t: tUtm } = useTranslation('utmListFilters');
    const navigate = useNavigate();
    const utm = useUtmBuilderEnabled();
    const params = { instituteId, fromDate, toDate };

    const query = useQuery({
        queryKey: utmDashboardQueryKey(params),
        queryFn: () => fetchUtmDashboard(params),
        enabled: !!instituteId && utm.enabled,
        staleTime: 60_000,
        retry: false,
    });

    const trend = query.data?.trend ?? [];
    const trendSeries = [
        { key: 'people' as const, label: t('trend.peopleLegend') },
        { key: 'touches' as const, label: t('trend.touchesLegend') },
    ];

    const [sortKey, setSortKey] = useState<SortKey>('people');
    const [sortDir, setSortDir] = useState<'asc' | 'desc'>('desc');

    const rate = (r: { people: number; enrolled: number }) =>
        r.people > 0 ? (r.enrolled / r.people) * 100 : null;

    const rows = useMemo(() => {
        const list = [...(query.data?.campaigns ?? [])];
        const valueOf = (r: UtmDashboardCampaignRow): string | number | null =>
            sortKey === 'rate' ? rate(r) : r[sortKey];
        list.sort((a, b) => {
            const av = valueOf(a);
            const bv = valueOf(b);
            if (av == null && bv == null) return 0;
            if (av == null) return 1;
            if (bv == null) return -1;
            if (typeof av === 'number' && typeof bv === 'number') {
                return sortDir === 'asc' ? av - bv : bv - av;
            }
            const s = String(av).localeCompare(String(bv));
            return sortDir === 'asc' ? s : -s;
        });
        return list;
    }, [query.data, sortKey, sortDir]);

    const toggleSort = (k: SortKey) => {
        if (sortKey === k) {
            setSortDir((d) => (d === 'asc' ? 'desc' : 'asc'));
        } else {
            setSortKey(k);
            setSortDir(
                k === 'utm_campaign' || k === 'utm_source' || k === 'utm_medium' ? 'asc' : 'desc'
            );
        }
    };

    /** Drill through to Recent Leads filtered on one dimension value. */
    const openLeads = (dimension: UtmFilterDimension, value: string | null) => {
        if (!value) return;
        void navigate({
            to: RECENT_LEADS_ROUTE,
            search: { [UTM_SEARCH_PARAM[dimension]]: value, range: 'ALL' } as never,
        });
    };

    const openCampaignRow = (r: UtmDashboardCampaignRow) => {
        void navigate({
            to: RECENT_LEADS_ROUTE,
            search: {
                utmCampaign: r.utm_campaign ?? undefined,
                utmSource: r.utm_source ?? undefined,
                utmMedium: r.utm_medium ?? undefined,
                utmChannel: r.source_type ?? undefined,
                range: 'ALL',
            } as never,
        });
    };

    const sourceTypeLabel = (key: string | null) =>
        key
            ? tUtm(SOURCE_TYPE_LABEL_KEYS[key] ?? 'sourceTypes.custom', { defaultValue: key })
            : null;

    // ── Gates ──────────────────────────────────────────────────────────
    if (!utm.isResolved) return <ReportTabSkeleton />;
    if (!utm.enabled) {
        return (
            <ReportSection title={t('title')}>
                <EmptyState
                    compact
                    title={t('disabled.body')}
                    action={
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="medium"
                            onClick={() =>
                                navigate({
                                    to: '/settings',
                                    search: { selectedTab: 'utmSettings' },
                                })
                            }
                        >
                            {t('disabled.cta')}
                        </MyButton>
                    }
                />
            </ReportSection>
        );
    }
    if (query.isLoading) return <ReportTabSkeleton />;
    if (query.isError) {
        return <ReportErrorState error={query.error} onRetry={() => query.refetch()} />;
    }

    const data = query.data;
    const totals = data?.totals;
    const noData = !totals || totals.touches === 0;
    const topCampaign = data?.by_campaign.find((b) => b.key !== null) ?? null;
    const coverage =
        totals && totals.leads_in_window > 0
            ? (totals.attributed_leads_in_window / totals.leads_in_window) * 100
            : null;
    const enrolRate = totals && totals.people > 0 ? (totals.enrolled / totals.people) * 100 : null;

    const breakdown = (
        title: string,
        icon: React.ReactNode,
        buckets: UtmDashboardBucket[] | undefined,
        dimension: UtmFilterDimension,
        labelFor: (key: string | null) => string | null = (k) => k
    ) => {
        const list = (buckets ?? []).filter((b) => b.key !== null).slice(0, 8);
        const total = Math.max(1, ...list.map((b) => b.people));
        return (
            <BreakdownCard title={title}>
                {list.length === 0 ? (
                    <EmptyHint message={t('breakdown.empty')} />
                ) : (
                    list.map((b) => (
                        <BreakdownBar
                            key={b.key ?? '__none__'}
                            label={labelFor(b.key) ?? t('breakdown.none')}
                            count={b.people}
                            total={total}
                            converted={b.enrolled}
                            onClick={() => openLeads(dimension, b.key)}
                        />
                    ))
                )}
            </BreakdownCard>
        );
    };

    return (
        <div className="flex flex-col gap-6">
            {/* KPI strip */}
            <StatStrip columns={5}>
                <Stat
                    label={t('kpis.people.label')}
                    value={fmtNumber(totals?.people ?? 0)}
                    hint={t('kpis.people.sub', { touches: fmtNumber(totals?.touches ?? 0) })}
                />
                <Stat
                    label={t('kpis.enrolled.label')}
                    value={fmtNumber(totals?.enrolled ?? 0)}
                    hint={
                        enrolRate == null
                            ? t('kpis.enrolled.subNone')
                            : t('kpis.enrolled.sub', { rate: fmtPct(enrolRate) })
                    }
                />
                <Stat
                    label={t('kpis.campaigns.label')}
                    value={fmtNumber(totals?.distinct_campaigns ?? 0)}
                    hint={t('kpis.campaigns.sub', {
                        sources: fmtNumber(totals?.distinct_sources ?? 0),
                    })}
                />
                <Stat
                    label={t('kpis.coverage.label')}
                    value={coverage == null ? '—' : fmtPct(coverage)}
                    hint={t('kpis.coverage.sub', {
                        attributed: fmtNumber(totals?.attributed_leads_in_window ?? 0),
                        total: fmtNumber(totals?.leads_in_window ?? 0),
                    })}
                    tone={coverage != null && coverage < 25 ? 'warning' : 'neutral'}
                />
                <Stat
                    label={t('kpis.topCampaign.label')}
                    value={topCampaign?.key ?? '—'}
                    hint={
                        topCampaign
                            ? t('kpis.topCampaign.sub', { people: fmtNumber(topCampaign.people) })
                            : t('kpis.topCampaign.subNone')
                    }
                    onClick={topCampaign ? () => openLeads('campaign', topCampaign.key) : undefined}
                />
            </StatStrip>

            {noData ? (
                <ReportSection title={t('title')}>
                    <EmptyState compact title={t('empty.title')} description={t('empty.body')} />
                </ReportSection>
            ) : (
                <>
                    {/* Trend */}
                    <ReportSection
                        title={t('trend.title')}
                        actions={<TrendLegend series={trendSeries} />}
                    >
                        {trend.length === 0 ? (
                            <EmptyState compact title={t('trend.noData')} />
                        ) : (
                            <TrendChart
                                data={trend}
                                x="date"
                                series={trendSeries}
                                formatX={fmtDayShort}
                                label={t('trend.ariaLabel')}
                            />
                        )}
                    </ReportSection>

                    {/* Breakdowns */}
                    <div className="grid grid-cols-1 gap-4 md:grid-cols-2 xl:grid-cols-3">
                        {breakdown(
                            tUtm('dimensions.source'),
                            <Megaphone size={16} />,
                            data?.by_source,
                            'source'
                        )}
                        {breakdown(
                            tUtm('dimensions.medium'),
                            <LinkIcon size={16} />,
                            data?.by_medium,
                            'medium'
                        )}
                        {breakdown(
                            tUtm('dimensions.campaign'),
                            <Tag size={16} />,
                            data?.by_campaign,
                            'campaign'
                        )}
                        {breakdown(
                            tUtm('dimensions.sourceType'),
                            <Target size={16} />,
                            data?.by_source_type,
                            'source_type',
                            sourceTypeLabel
                        )}
                        {(data?.by_content ?? []).some((b) => b.key) &&
                            breakdown(
                                tUtm('dimensions.content'),
                                <Tag size={16} />,
                                data?.by_content,
                                'content'
                            )}
                        {(data?.by_term ?? []).some((b) => b.key) &&
                            breakdown(
                                tUtm('dimensions.term'),
                                <Tag size={16} />,
                                data?.by_term,
                                'term'
                            )}
                    </div>

                    {/* Campaign matrix */}
                    <ReportSection
                        title={t('table.title')}
                        actions={
                            <ExportWithColumnPickerButton
                                filename={`utm-campaigns_${fromDate}_${toDate}.csv`}
                                disabled={rows.length === 0}
                                getHeadersAndRows={() => ({
                                    headers: [
                                        t('table.columns.campaign'),
                                        t('table.columns.source'),
                                        t('table.columns.medium'),
                                        t('table.columns.channel'),
                                        t('table.columns.people'),
                                        t('table.columns.touches'),
                                        t('table.columns.enrolled'),
                                        t('table.columns.rate'),
                                        t('table.columns.firstSeen'),
                                        t('table.columns.lastSeen'),
                                    ],
                                    rows: rows.map((r) => [
                                        r.utm_campaign ?? '',
                                        r.utm_source ?? '',
                                        r.utm_medium ?? '',
                                        sourceTypeLabel(r.source_type) ?? '',
                                        r.people,
                                        r.touches,
                                        r.enrolled,
                                        rate(r),
                                        r.first_seen ?? '',
                                        r.last_seen ?? '',
                                    ]),
                                })}
                            />
                        }
                    >
                        {rows.length === 0 ? (
                            <EmptyHint message={t('table.empty')} />
                        ) : (
                            <Table flush>
                                <TableHeader>
                                    <TableRow className="whitespace-nowrap">
                                        <SortableHeader
                                            label={t('table.columns.campaign')}
                                            sortKey="utm_campaign"
                                            current={sortKey}
                                            dir={sortDir}
                                            onClick={toggleSort}
                                            align="left"
                                        />
                                        <SortableHeader
                                            label={t('table.columns.source')}
                                            sortKey="utm_source"
                                            current={sortKey}
                                            dir={sortDir}
                                            onClick={toggleSort}
                                            align="left"
                                        />
                                        <SortableHeader
                                            label={t('table.columns.medium')}
                                            sortKey="utm_medium"
                                            current={sortKey}
                                            dir={sortDir}
                                            onClick={toggleSort}
                                            align="left"
                                        />
                                        <TableHead>{t('table.columns.channel')}</TableHead>
                                        <SortableHeader
                                            label={t('table.columns.people')}
                                            sortKey="people"
                                            current={sortKey}
                                            dir={sortDir}
                                            onClick={toggleSort}
                                        />
                                        <SortableHeader
                                            label={t('table.columns.enrolled')}
                                            sortKey="enrolled"
                                            current={sortKey}
                                            dir={sortDir}
                                            onClick={toggleSort}
                                        />
                                        <SortableHeader
                                            label={t('table.columns.rate')}
                                            sortKey="rate"
                                            current={sortKey}
                                            dir={sortDir}
                                            onClick={toggleSort}
                                        />
                                        <TableHead className="text-end">
                                            {t('table.columns.lastSeen')}
                                        </TableHead>
                                    </TableRow>
                                </TableHeader>
                                <TableBody>
                                    {rows.map((r, i) => (
                                        <TableRow
                                            key={`${r.utm_campaign}|${r.utm_source}|${r.utm_medium}|${r.source_type}|${i}`}
                                            className="group cursor-pointer"
                                            onClick={() => openCampaignRow(r)}
                                        >
                                            <TableCell>
                                                <span className="flex items-center gap-1 font-medium text-neutral-900">
                                                    {r.utm_campaign ?? (
                                                        <span className="italic text-neutral-500">
                                                            {t('table.noValue')}
                                                        </span>
                                                    )}
                                                    <CaretRight
                                                        size={12}
                                                        className="text-neutral-300 transition-colors group-hover:text-neutral-500"
                                                    />
                                                </span>
                                            </TableCell>
                                            <TableCell>{r.utm_source ?? '—'}</TableCell>
                                            <TableCell>{r.utm_medium ?? '—'}</TableCell>
                                            <TableCell className="text-neutral-600">
                                                {sourceTypeLabel(r.source_type) ?? '—'}
                                            </TableCell>
                                            <TableCell className="text-end">
                                                {fmtNumber(r.people)}
                                                {r.touches !== r.people && (
                                                    <span className="ms-1 text-caption text-neutral-500">
                                                        {t('table.touchesInline', {
                                                            touches: fmtNumber(r.touches),
                                                        })}
                                                    </span>
                                                )}
                                            </TableCell>
                                            <TableCell className="text-end font-medium">
                                                {fmtNumber(r.enrolled)}
                                            </TableCell>
                                            <TableCell
                                                className={cn('text-end', convRateClass(rate(r)))}
                                            >
                                                {fmtPct(rate(r))}
                                            </TableCell>
                                            <TableCell className="text-end text-caption text-neutral-600">
                                                {r.last_seen ? fmtDay(r.last_seen) : '—'}
                                            </TableCell>
                                        </TableRow>
                                    ))}
                                </TableBody>
                            </Table>
                        )}
                    </ReportSection>
                </>
            )}
        </div>
    );
}
