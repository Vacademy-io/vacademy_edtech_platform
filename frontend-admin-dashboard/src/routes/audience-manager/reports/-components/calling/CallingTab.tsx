/**
 * CallingTab — the "Calling" tab of the Reports Center
 * (/audience-manager/reports?tab=calling). Lazy-imported by the Reports shell;
 * the shell owns the page chrome + filter bar and passes the applied window in
 * via props (contract-fixed default export + props shape — do not change).
 *
 * Sections (top to bottom):
 *   1. KPI row — total dials · connected · connect rate · total talk time,
 *      derived client-side from the calls-daily `days[]` payload.
 *   2. Daily call activity — calls made, and the ones that connected, on the shared TrendChart.
 *   3. Per-counsellor table — sortable, outcome chips, client-side CSV export.
 *   4. Hourly heatmap — 7×24 CSS grid, cell intensity = dials on the
 *      primary-* token scale, native-title tooltips.
 *
 * Day/hour buckets arrive pre-bucketed in the institute's report timezone
 * (Settings → Lead settings → Reports), so no client-side TZ math happens here.
 *
 * The reports endpoints may not exist on the backend yet (post-merge,
 * pre-deploy) — a 404 (or the gateway's empty 403 for unknown paths) renders a
 * single "deploy pending" notice instead of broken sections.
 */
import { Fragment, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { ArrowsClockwise, DownloadSimple } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { MyButton } from '@/components/design-system/button';
import { CallIntelligenceSummary } from '@/components/shared/leads';
import { TELEPHONY_CALL_STATUSES, humanizeCallStatus } from '@/hooks/use-lead-report-settings';
import {
    callsDailyQueryKey,
    callsHeatmapQueryKey,
    fetchCallsDaily,
    fetchCallsHeatmap,
    isReportEndpointMissing,
    type CallingReportParams,
    type CallsByCounsellorRow,
    type CallsHeatmapCell,
} from './calling-reports-service';
import { buildCsv, downloadCsv } from './calling-csv';
import { fmtDayShort, SortableHeader } from '../report-shared';
import { useDataPrivacy } from '@/lib/privacy/data-privacy';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { EmptyState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';
import { TrendChart, TrendLegend } from '@/components/design-system/charts/trend-chart';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';

// ── Formatting helpers ─────────────────────────────────────────────────

function fmtNumber(n: number | null | undefined): string {
    if (n == null || Number.isNaN(n)) return '—';
    return n.toLocaleString();
}

function fmtPct(p: number | null | undefined): string {
    if (p == null || Number.isNaN(p)) return '—';
    return `${p.toFixed(1)}%`;
}

/** Total talk time as h:mm (e.g. 7380s → "2:03"). */
function fmtTalkHm(seconds: number | null | undefined): string {
    if (seconds == null || Number.isNaN(seconds)) return '—';
    const total = Math.max(0, Math.round(seconds));
    const h = Math.floor(total / 3600);
    const m = Math.floor((total % 3600) / 60);
    return `${h}:${String(m).padStart(2, '0')}`;
}

/** Per-call duration as m:ss (e.g. 275s → "4:35"). */
function fmtMinSec(seconds: number | null | undefined): string {
    if (seconds == null || Number.isNaN(seconds)) return '—';
    const total = Math.max(0, Math.round(seconds));
    const m = Math.floor(total / 60);
    const s = total % 60;
    return `${m}:${String(s).padStart(2, '0')}`;
}

/** Union of outcome keys across rows, ordered by the backend enum's lifecycle order. */
function orderedOutcomeKeys(rows: CallsByCounsellorRow[]): string[] {
    const present = new Set<string>();
    for (const r of rows) {
        for (const k of Object.keys(r.outcomes ?? {})) present.add(k);
    }
    const enumOrder = TELEPHONY_CALL_STATUSES.filter((s) => present.has(s));
    const unknown = [...present].filter(
        (k) => !(TELEPHONY_CALL_STATUSES as readonly string[]).includes(k)
    );
    return [...enumOrder, ...unknown.sort()];
}

// ── Main component (contract-fixed export + props) ─────────────────────

export default function CallingTab(props: {
    instituteId: string;
    fromDate: string;
    toDate: string;
    teamId?: string;
    counsellorUserId?: string;
}) {
    const { instituteId, fromDate, toDate, teamId, counsellorUserId } = props;
    const { blockExport } = useDataPrivacy();
    const { t } = useTranslation('audienceManagerCallingTab');
    const params: CallingReportParams = { instituteId, fromDate, toDate, teamId, counsellorUserId };

    // Don't burn retries on endpoints that aren't deployed yet.
    const retryUnlessMissing = (failureCount: number, error: unknown) =>
        !isReportEndpointMissing(error) && failureCount < 2;

    const dailyQuery = useQuery({
        queryKey: callsDailyQueryKey(params),
        queryFn: () => fetchCallsDaily(params),
        enabled: !!instituteId,
        staleTime: 60_000,
        retry: retryUnlessMissing,
    });
    const heatmapQuery = useQuery({
        queryKey: callsHeatmapQueryKey(params),
        queryFn: () => fetchCallsHeatmap(params),
        enabled: !!instituteId,
        staleTime: 60_000,
        retry: retryUnlessMissing,
    });

    const daily = dailyQuery.data;
    const days = useMemo(() => daily?.days ?? [], [daily]);
    const dailySeries = [
        { key: 'dials' as const, label: t('dailyChart.legendDials') },
        { key: 'connected' as const, label: t('dailyChart.legendConnected') },
    ];
    const byCounsellor = useMemo(() => daily?.by_counsellor ?? [], [daily]);

    // KPI totals derived client-side from days[] (contract: no totals object on the wire).
    const totals = useMemo(() => {
        const dials = days.reduce((s, d) => s + d.dials, 0);
        const connected = days.reduce((s, d) => s + d.connected, 0);
        const talkSeconds = days.reduce((s, d) => s + d.talk_seconds, 0);
        return {
            dials,
            connected,
            connectRate: dials > 0 ? (connected / dials) * 100 : null,
            talkSeconds,
        };
    }, [days]);

    if (!instituteId) {
        return <EmptyBlock message={t('empty.pickInstitute')} />;
    }

    // Both endpoints ship in the same backend release — one notice for the tab.
    if (
        (dailyQuery.isError && isReportEndpointMissing(dailyQuery.error)) ||
        (heatmapQuery.isError && isReportEndpointMissing(heatmapQuery.error))
    ) {
        return <DeployPendingNotice />;
    }

    const dailyLoading = dailyQuery.isLoading;
    // Nobody called in this range: one card says so, not one per chart.
    const quiet =
        dailyQuery.isSuccess &&
        !heatmapQuery.isLoading &&
        totals.dials === 0 &&
        byCounsellor.length === 0 &&
        (heatmapQuery.data?.cells.length ?? 0) === 0;

    const exportDailyCsv = () => {
        const csv = buildCsv(
            [
                t('csv.daily.date'),
                t('csv.daily.dials'),
                t('csv.daily.connected'),
                t('csv.daily.connectRate'),
                t('csv.daily.talkTime'),
            ],
            days.map((d) => [
                d.date,
                d.dials,
                d.connected,
                d.connect_rate != null ? d.connect_rate.toFixed(1) : '',
                d.talk_seconds,
            ])
        );
        downloadCsv(`calling-daily-${fromDate}-to-${toDate}.csv`, csv);
    };

    const exportCounsellorCsv = () => {
        const outcomeKeys = orderedOutcomeKeys(byCounsellor);
        const csv = buildCsv(
            [
                t('csv.counsellor.counsellor'),
                t('csv.counsellor.dials'),
                t('csv.counsellor.connected'),
                t('csv.counsellor.connectRate'),
                t('csv.counsellor.talkTime'),
                t('csv.counsellor.avgCall'),
                ...outcomeKeys.map(humanizeCallStatus),
            ],
            byCounsellor.map((r) => [
                r.name,
                r.dials,
                r.connected,
                r.connect_rate != null ? r.connect_rate.toFixed(1) : '',
                r.talk_seconds,
                r.avg_call_seconds != null ? Math.round(r.avg_call_seconds) : '',
                ...outcomeKeys.map((k) => r.outcomes?.[k] ?? 0),
            ])
        );
        downloadCsv(`calling-counsellors-${fromDate}-to-${toDate}.csv`, csv);
    };

    const fromMillis = Number.isNaN(new Date(fromDate).getTime())
        ? undefined
        : new Date(fromDate).getTime();
    const toMillis = Number.isNaN(new Date(`${toDate}T23:59:59`).getTime())
        ? undefined
        : new Date(`${toDate}T23:59:59`).getTime();

    return (
        <div className="flex flex-col gap-6">
            {/* 0 — Call Intelligence roll-up (team scope = acting user's reporting line) */}
            <CallIntelligenceSummary
                mode="team"
                instituteId={instituteId}
                fromMillis={fromMillis}
                toMillis={toMillis}
            />
            {/* 1 — KPI row */}
            <StatStrip>
                <Stat label={t('kpi.totalDials.label')} value={fmtNumber(totals.dials)} hint={
                        days.length > 0
                            ? t('kpi.totalDials.sub', { count: days.length })
                            : undefined
                    } loading={dailyLoading} />
                <Stat label={t('kpi.connected.label')} value={fmtNumber(totals.connected)} hint={
                        totals.dials > 0
                            ? t('kpi.connected.sub', {
                                  count: totals.dials,
                                  dials: fmtNumber(totals.dials),
                              })
                            : undefined
                    } loading={dailyLoading} />
                <Stat
                    label={t('kpi.connectRate.label')}
                    value={fmtPct(totals.connectRate)}
                    hint={t('kpi.connectRate.sub')}
                    loading={dailyLoading}
                />
                <Stat
                    label={t('kpi.talkTime.label')}
                    value={fmtTalkHm(totals.talkSeconds)}
                    hint={t('kpi.talkTime.sub')}
                    loading={dailyLoading}
                />
            </StatStrip>

            {quiet && (
                <SectionCard title={t('dailyChart.heading')}>
                    <EmptyBlock message={t('empty.noCallsInRange')} />
                </SectionCard>
            )}

            {!quiet && (
            <>
            {/* 2 — Daily dials vs connected */}
            <SectionCard
                title={t('dailyChart.heading')}
                actions={<div className="flex items-center gap-4">
                        <TrendLegend series={dailySeries} />
                        {!blockExport && (
                            <MyButton
                                buttonType="secondary"
                                scale="small"
                                onClick={exportDailyCsv}
                                disable={days.length === 0}
                            >
                                <span className="flex items-center gap-2">
                                    <DownloadSimple size={14} />
                                    {t('dailyChart.exportCsv')}
                                </span>
                            </MyButton>
                        )}
                    </div>}
                bodyClassName="flex flex-col gap-4"
            >
                {dailyLoading ? (
                    <LoadingBlock />
                ) : dailyQuery.isError ? (
                    <ErrorNotice onRetry={() => dailyQuery.refetch()} />
                ) : days.length === 0 ? (
                    <EmptyBlock message={t('empty.noCallsInRange')} />
                ) : (
                    <TrendChart
                        data={days}
                        x="date"
                        series={dailySeries}
                        formatX={fmtDayShort}
                        label={t('dailyChart.ariaLabel')}
                        emptyText={t('empty.noCallsInRange')}
                    />
                )}
            </SectionCard>

            {/* 3 — Per-counsellor table */}
            <SectionCard
                title={t('counsellorTable.heading')}
                actions={!blockExport && (
                    <MyButton
                        buttonType="secondary"
                        scale="small"
                        onClick={exportCounsellorCsv}
                        disable={byCounsellor.length === 0}
                    >
                        <span className="flex items-center gap-2">
                            <DownloadSimple size={14} />
                            {t('counsellorTable.exportCsv')}
                        </span>
                    </MyButton>
                )}
                bodyClassName="flex flex-col gap-4"
            >
                {dailyLoading ? (
                    <LoadingBlock />
                ) : dailyQuery.isError ? (
                    <ErrorNotice onRetry={() => dailyQuery.refetch()} />
                ) : byCounsellor.length === 0 ? (
                    <EmptyBlock message={t('empty.noCounsellorActivity')} />
                ) : (
                    <CounsellorCallsTable rows={byCounsellor} />
                )}
            </SectionCard>

            {/* 4 — Hourly heatmap */}
            <SectionCard
                title={t('heatmap.heading')}
                actions={<span className="text-caption text-neutral-500">{t('heatmap.timezoneNote')}</span>}
                bodyClassName="flex flex-col gap-4"
            >
                {heatmapQuery.isLoading ? (
                    <LoadingBlock />
                ) : heatmapQuery.isError ? (
                    <ErrorNotice onRetry={() => heatmapQuery.refetch()} />
                ) : (heatmapQuery.data?.cells.length ?? 0) === 0 ? (
                    <EmptyBlock message={t('empty.noCallsInRange')} />
                ) : (
                    <CallsHeatmap cells={heatmapQuery.data?.cells ?? []} />
                )}
            </SectionCard>
            </>
            )}
        </div>
    );
}

// ── Shared states ──────────────────────────────────────────────────────

/** The reports endpoints aren't on this backend yet (immediate post-merge reality). */
function DeployPendingNotice() {
    const { t } = useTranslation('audienceManagerCallingTab');
    return (
        <EmptyState
            title={t('deployPending.title')}
            description={t('deployPending.description')}
        />
    );
}

function ErrorNotice({ onRetry }: { onRetry: () => void }) {
    const { t } = useTranslation('audienceManagerCallingTab');
    return (
        <EmptyState
            compact
            tone="danger"
            title={t('error.loadFailed')}
            action={<MyButton buttonType="secondary" scale="small" onClick={onRetry}>
                    <span className="flex items-center gap-2">
                        <ArrowsClockwise size={14} />
                        {t('error.retry')}
                    </span>
                </MyButton>}
        />
    );
}

function LoadingBlock() {
    return <div className="h-40 animate-pulse rounded-lg bg-neutral-100" />;
}

function EmptyBlock({ message }: { message: string }) {
    return <EmptyState compact title={message} />;
}

// ── Sortable per-counsellor table ──────────────────────────────────────

type SortKey =
    | 'name'
    | 'dials'
    | 'connected'
    | 'connect_rate'
    | 'talk_seconds'
    | 'avg_call_seconds';

function CounsellorCallsTable({ rows }: { rows: CallsByCounsellorRow[] }) {
    const { t } = useTranslation('audienceManagerCallingTab');
    const [sortKey, setSortKey] = useState<SortKey>('dials');
    const [sortDir, setSortDir] = useState<'asc' | 'desc'>('desc');

    const sortedRows = useMemo(() => {
        const copy = [...rows];
        copy.sort((a, b) => {
            const av = a[sortKey];
            const bv = b[sortKey];
            // Nulls sink to the bottom regardless of direction.
            if (av == null && bv == null) return 0;
            if (av == null) return 1;
            if (bv == null) return -1;
            if (typeof av === 'number' && typeof bv === 'number') {
                return sortDir === 'asc' ? av - bv : bv - av;
            }
            const s = String(av).localeCompare(String(bv));
            return sortDir === 'asc' ? s : -s;
        });
        return copy;
    }, [rows, sortKey, sortDir]);

    const toggleSort = (k: SortKey) => {
        if (sortKey === k) {
            setSortDir((d) => (d === 'asc' ? 'desc' : 'asc'));
        } else {
            setSortKey(k);
            setSortDir(k === 'name' ? 'asc' : 'desc');
        }
    };

    return (
        <Table flush>
                <TableHeader>
                    <TableRow className="whitespace-nowrap">
                        <SortableHeader
                            label={t('counsellorTable.headers.counsellor')}
                            sortKey="name"
                            current={sortKey}
                            dir={sortDir}
                            onClick={toggleSort}
                            align="left"
                        />
                        <SortableHeader
                            label={t('counsellorTable.headers.dials')}
                            sortKey="dials"
                            current={sortKey}
                            dir={sortDir}
                            onClick={toggleSort}
                        />
                        <SortableHeader
                            label={t('counsellorTable.headers.connected')}
                            sortKey="connected"
                            current={sortKey}
                            dir={sortDir}
                            onClick={toggleSort}
                        />
                        <SortableHeader
                            label={t('counsellorTable.headers.connectRate')}
                            sortKey="connect_rate"
                            current={sortKey}
                            dir={sortDir}
                            onClick={toggleSort}
                        />
                        <SortableHeader
                            label={t('counsellorTable.headers.talkTime')}
                            sortKey="talk_seconds"
                            current={sortKey}
                            dir={sortDir}
                            onClick={toggleSort}
                        />
                        <SortableHeader
                            label={t('counsellorTable.headers.avgCall')}
                            sortKey="avg_call_seconds"
                            current={sortKey}
                            dir={sortDir}
                            onClick={toggleSort}
                        />
                        <TableHead>
                            {t('counsellorTable.headers.outcomes')}
                        </TableHead>
                    </TableRow>
                </TableHeader>
                <TableBody>
                    {sortedRows.map((r) => (
                        <TableRow
                            key={r.user_id}
                        >
                            <TableCell className="font-medium text-neutral-900">{r.name}</TableCell>
                            <TableCell className="text-end">{r.dials}</TableCell>
                            <TableCell className="text-end">
                                {r.connected}
                            </TableCell>
                            <TableCell className="text-end">{fmtPct(r.connect_rate)}</TableCell>
                            <TableCell className="text-end">
                                {fmtTalkHm(r.talk_seconds)}
                            </TableCell>
                            <TableCell className="text-end">
                                {fmtMinSec(r.avg_call_seconds)}
                            </TableCell>
                            <TableCell>
                                <Outcomes outcomes={r.outcomes} />
                            </TableCell>
                        </TableRow>
                    ))}
                </TableBody>
            </Table>
    );
}

/** How the calls ended, most common first: "Completed 12 · No answer 5". */
function Outcomes({ outcomes }: { outcomes: Record<string, number> }) {
    const entries = Object.entries(outcomes ?? {})
        .filter(([, n]) => n > 0)
        .sort((a, b) => b[1] - a[1]);
    if (entries.length === 0) return <span className="text-neutral-500">—</span>;
    return (
        <span className="text-caption text-neutral-600">
            {entries.map(([status, n], i) => (
                <Fragment key={status}>
                    {i > 0 && ' · '}
                    <span className="whitespace-nowrap">
                        {humanizeCallStatus(status)}{' '}
                        <span className="font-medium text-neutral-900">{fmtNumber(n)}</span>
                    </span>
                </Fragment>
            ))}
        </span>
    );
}

// ── Hourly heatmap (7×24 CSS grid, no chart library) ───────────────────

/** dow 1 = Monday … 7 = Sunday (backend contract). */
const DOW_KEYS = ['mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'] as const;
const HOURS = Array.from({ length: 24 }, (_, h) => h);

/** Intensity buckets relative to the busiest cell — static classes so Tailwind keeps them. */
function heatClass(dials: number, max: number): string {
    if (dials <= 0 || max <= 0) return 'bg-neutral-100';
    const f = dials / max;
    if (f <= 0.2) return 'bg-primary-100';
    if (f <= 0.4) return 'bg-primary-200';
    if (f <= 0.6) return 'bg-primary-300';
    if (f <= 0.8) return 'bg-primary-400';
    return 'bg-primary-500';
}

const HEAT_LEGEND_CLASSES = [
    'bg-neutral-100',
    'bg-primary-100',
    'bg-primary-200',
    'bg-primary-300',
    'bg-primary-400',
    'bg-primary-500',
] as const;

function CallsHeatmap({ cells }: { cells: CallsHeatmapCell[] }) {
    const { t } = useTranslation('audienceManagerCallingTab');
    const dowLabels = DOW_KEYS.map((k) => t(`heatmap.days.${k}`));
    const byKey = useMemo(() => {
        const m = new Map<string, CallsHeatmapCell>();
        for (const c of cells) m.set(`${c.dow}-${c.hour}`, c);
        return m;
    }, [cells]);
    const max = useMemo(() => cells.reduce((mx, c) => Math.max(mx, c.dials), 0), [cells]);

    return (
        <div className="flex flex-col gap-3">
            <div className="overflow-x-auto">
                {/* Single 25-column grid (day label + 24 hour cells) keeps the header row
                    and every day row column-aligned. Tailwind's static grid-cols scale
                    tops out at 12, so the 24-column template is set inline — a layout
                    template, not a color/spacing/type token. */}
                <div
                    className="grid gap-0.5"
                    style={{ gridTemplateColumns: 'auto repeat(24, minmax(18px, 1fr))' }}
                >
                    {/* Hour header row (label every 3 hours to avoid clutter) */}
                    <span aria-hidden="true" />
                    {HOURS.map((h) => (
                        <span key={`hh-${h}`} className="pb-1 text-center text-caption text-neutral-500">
                            {h % 3 === 0 ? h : ''}
                        </span>
                    ))}
                    {dowLabels.map((label, i) => {
                        const dow = i + 1; // 1 = Mon … 7 = Sun
                        return (
                            <Fragment key={dow}>
                                <span className="pe-2 text-caption leading-5 text-neutral-500">
                                    {label}
                                </span>
                                {HOURS.map((h) => {
                                    const cell = byKey.get(`${dow}-${h}`);
                                    const dials = cell?.dials ?? 0;
                                    const connected = cell?.connected ?? 0;
                                    const pct =
                                        dials > 0 ? Math.round((connected / dials) * 100) : null;
                                    const hourLabel = `${String(h).padStart(2, '0')}:00`;
                                    return (
                                        <div
                                            key={h}
                                            title={
                                                dials > 0
                                                    ? t('heatmap.tooltip.withDials', {
                                                          day: label,
                                                          hour: hourLabel,
                                                          count: dials,
                                                          pct,
                                                      })
                                                    : t('heatmap.tooltip.noDials', {
                                                          day: label,
                                                          hour: hourLabel,
                                                      })
                                            }
                                            className={cn('h-5 rounded-sm', heatClass(dials, max))}
                                        />
                                    );
                                })}
                            </Fragment>
                        );
                    })}
                </div>
            </div>
            {/* Intensity legend */}
            <div className="flex items-center justify-end gap-1 text-caption text-neutral-500">
                <span className="me-1">{t('heatmap.legendFewer')}</span>
                {HEAT_LEGEND_CLASSES.map((c) => (
                    <span key={c} className={cn('size-3 rounded-sm', c)} />
                ))}
                <span className="ms-1">{t('heatmap.legendMore')}</span>
            </div>
        </div>
    );
}
