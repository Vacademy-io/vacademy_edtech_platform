/**
 * Reports Center — Funnel tab.
 *
 * Stage throughput + dwell time from GET /v1/reports/funnel-velocity:
 * an overall KPI pair (median days to convert · conversion rate), visual
 * stage bars (entered volume, div-bar idiom shared with the breakdown cards),
 * and a stage table (Entered · In stage now · Median days · Advanced % ·
 * Regressed) ordered by the status catalog's display_order. Stages drill
 * through to Recent Leads pre-filtered by ?status=<status_key>.
 */
import { Fragment, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { CaretDown, CaretRight } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import {
    fetchFunnelVelocity,
    funnelVelocityQueryKey,
    type FunnelStage,
} from '../-services/get-crm-reports';
import {
    convRateClass,
    EmptyHint,
    ExportWithColumnPickerButton,
    fmtDays,
    fmtNumber,
    fmtPct,
    ReportErrorState,
    ReportSection,
    type ReportTabProps,
    ReportTabSkeleton,
} from './report-shared';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { Meter } from '@/components/design-system/meter';

/** Where the stage drill-through lands. */
const RECENT_LEADS_ROUTE = '/audience-manager/recent-leads' as const;

/**
 * A sub-status inside a funnel stage (Lost › Fees too high). Additive on the stage row; every
 * metric is optional so an older backend (no sub_stages) or a partial payload renders safely.
 */
interface FunnelSubStage {
    status_key: string;
    label?: string | null;
    color?: string | null;
    display_order?: number | null;
    entered?: number | null;
    current_stock?: number | null;
    median_days_in_stage?: number | null;
    advanced?: number | null;
    advanced_rate?: number | null;
    regressed?: number | null;
}
type FunnelStageRow = FunnelStage & { sub_stages?: FunnelSubStage[] | null };

/** Sub-stages of a stage that have any activity, in display order. */
function subStagesOf(stage: FunnelStageRow): FunnelSubStage[] {
    if (!Array.isArray(stage.sub_stages)) return [];
    return stage.sub_stages
        .filter((sub) => sub && sub.status_key && sub.status_key !== stage.status_key)
        .filter((sub) => (sub.entered ?? 0) > 0 || (sub.current_stock ?? 0) > 0)
        .sort((a, b) => (a.display_order ?? 0) - (b.display_order ?? 0));
}

export function FunnelTab({
    instituteId,
    fromDate,
    toDate,
    teamId,
    counsellorUserId,
    audienceId,
}: ReportTabProps) {
    const { t } = useTranslation('audienceManagerFunnelTab');
    const navigate = useNavigate();
    const params = { instituteId, fromDate, toDate, teamId, counsellorUserId, audienceId };

    const query = useQuery({
        queryKey: funnelVelocityQueryKey(params),
        queryFn: () => fetchFunnelVelocity(params),
        enabled: !!instituteId,
        staleTime: 60_000,
        retry: false,
    });

    const stages = useMemo(
        () =>
            [...((query.data?.stages ?? []) as FunnelStageRow[])].sort(
                (a, b) => a.display_order - b.display_order
            ),
        [query.data]
    );
    const [openStages, setOpenStages] = useState<Set<string>>(() => new Set());
    const toggleStage = (key: string) =>
        setOpenStages((prev) => {
            const next = new Set(prev);
            if (next.has(key)) next.delete(key);
            else next.add(key);
            return next;
        });

    if (query.isLoading) return <ReportTabSkeleton />;
    if (query.isError) {
        return <ReportErrorState error={query.error} onRetry={() => query.refetch()} />;
    }

    const overall = query.data?.overall ?? null;
    // Only stage tables that actually carry sub-stages get the expand column.
    const hasSubStages = stages.some((s) => subStagesOf(s).length > 0);
    const maxEntered = Math.max(1, ...stages.map((s) => s.entered));

    // A stage key drills to the stage AND its sub-statuses (the server expands stage keys).
    const drill = (statusKey: string) =>
        navigate({ to: RECENT_LEADS_ROUTE, search: { status: statusKey } });

    return (
        <div className="flex flex-col gap-6">
            {/* Overall KPI pair */}
            <StatStrip columns={2}>
                <Stat
                    label={t('kpi.medianDaysToConvert.label')}
                    value={fmtDays(overall?.median_days_to_convert)}
                    hint={t('kpi.medianDaysToConvert.sub')}
                />
                <Stat
                    label={t('kpi.conversionRate.label')}
                    value={fmtPct(overall?.conversion_rate)}
                    hint={t('kpi.conversionRate.sub')}
                />
            </StatStrip>

            <ReportSection
                title={t('section.title')}
                actions={
                    <ExportWithColumnPickerButton
                        filename={`funnel-velocity_${fromDate}_${toDate}.csv`}
                        disabled={stages.length === 0}
                        getHeadersAndRows={() => ({
                            headers: [
                                t('csv.headers.stage'),
                                t('csv.headers.entered'),
                                t('csv.headers.inStageNow'),
                                t('csv.headers.medianDaysInStage'),
                                t('csv.headers.advanced'),
                                t('csv.headers.advancedPct'),
                                t('csv.headers.regressed'),
                            ],
                            rows: stages.flatMap((s) => [
                                [
                                    s.label || s.status_key,
                                    s.entered,
                                    s.current_stock,
                                    s.median_days_in_stage,
                                    s.advanced,
                                    s.advanced_rate,
                                    s.regressed,
                                ],
                                // Sub-stage rows follow their stage, labelled "Stage > Sub": Excel
                                // garbles the arrow the screen uses.
                                ...subStagesOf(s).map((sub) => [
                                    `${s.label || s.status_key} > ${sub.label || sub.status_key}`,
                                    sub.entered ?? null,
                                    sub.current_stock ?? null,
                                    sub.median_days_in_stage ?? null,
                                    sub.advanced ?? null,
                                    sub.advanced_rate ?? null,
                                    sub.regressed ?? null,
                                ]),
                            ]),
                        })}
                    />
                }
            >
                {stages.length === 0 ? (
                    <EmptyHint message={t('emptyHint')} />
                ) : (
                    <>
                        <Table flush>
                                <TableHeader>
                                    <TableRow className="whitespace-nowrap">
                                        <TableHead>
                                            {t('table.headers.stage')}
                                        </TableHead>
                                        <TableHead className="text-end">
                                            {t('table.headers.entered')}
                                        </TableHead>
                                        <TableHead className="text-end">
                                            {t('table.headers.inStageNow')}
                                        </TableHead>
                                        <TableHead className="text-end">
                                            {t('table.headers.medianDays')}
                                        </TableHead>
                                        <TableHead className="text-end">
                                            {t('table.headers.advancedPct')}
                                        </TableHead>
                                        <TableHead className="text-end">
                                            {t('table.headers.regressed')}
                                        </TableHead>
                                    </TableRow>
                                </TableHeader>
                                <TableBody>
                                    {stages.map((s) => {
                                        const subs = subStagesOf(s);
                                        const open = openStages.has(s.status_key);
                                        return (
                                        <Fragment key={s.status_key}>
                                        <TableRow
                                            className="group cursor-pointer"
                                            onClick={() => drill(s.status_key)}
                                        >
                                            <TableCell>
                                                <span className="flex items-center gap-2">
                                                    {hasSubStages && (
                                                        subs.length > 0 ? (
                                                            <button
                                                                type="button"
                                                                onClick={(e) => {
                                                                    e.stopPropagation();
                                                                    toggleStage(s.status_key);
                                                                }}
                                                                aria-expanded={open}
                                                                aria-label={
                                                                    open
                                                                        ? t('table.collapseStage', {
                                                                              defaultValue:
                                                                                  'Hide sub-statuses',
                                                                          })
                                                                        : t('table.expandStage', {
                                                                              defaultValue:
                                                                                  'Show sub-statuses',
                                                                          })
                                                                }
                                                                className="flex size-6 shrink-0 items-center justify-center rounded-md text-neutral-400 hover:bg-neutral-100 hover:text-neutral-700"
                                                            >
                                                                {open ? (
                                                                    <CaretDown size={12} />
                                                                ) : (
                                                                    <CaretRight size={12} />
                                                                )}
                                                            </button>
                                                        ) : (
                                                            <span
                                                                className="size-6 shrink-0"
                                                                aria-hidden="true"
                                                            />
                                                        )
                                                    )}
                                                    {/* Catalog colour from API — isolated dynamic style. */}
                                                    <span
                                                        className={cn(
                                                            'size-3 shrink-0 rounded-sm',
                                                            !s.color && 'bg-primary-500'
                                                        )}
                                                        style={
                                                            s.color
                                                                ? { backgroundColor: s.color }
                                                                : undefined
                                                        }
                                                    />
                                                    <span className="font-medium text-neutral-900">
                                                        {s.label || s.status_key}
                                                    </span>
                                                    <CaretRight
                                                        size={12}
                                                        className="text-neutral-300 transition-colors group-hover:text-neutral-500"
                                                    />
                                                </span>
                                            </TableCell>
                                            <EnteredCell value={s.entered} max={maxEntered} />
                                            <TableCell className="text-end">
                                                {fmtNumber(s.current_stock)}
                                            </TableCell>
                                            <TableCell className="text-end">
                                                {fmtDays(s.median_days_in_stage)}
                                            </TableCell>
                                            <TableCell className={cn('text-end', convRateClass(s.advanced_rate))}>
                                                {fmtPct(s.advanced_rate)}
                                            </TableCell>
                                            <TableCell className="text-end">
                                                {fmtNumber(s.regressed)}
                                            </TableCell>
                                        </TableRow>
                                        {open &&
                                            subs.map((sub) => (
                                                <SubStageRow
                                                    key={sub.status_key}
                                                    sub={sub}
                                                    maxEntered={maxEntered}
                                                    onClick={() => drill(sub.status_key)}
                                                />
                                            ))}
                                        </Fragment>
                                        );
                                    })}
                                </TableBody>
                            </Table>
                        <p className="text-caption text-neutral-500">{t('footnote')}</p>
                    </>
                )}
            </ReportSection>
        </div>
    );
}

// ── How many entered: the bar and its number ──────────────────────────

function EnteredCell({ value, max }: { value: number; max: number }) {
    return (
        <TableCell className="w-2/5 min-w-44">
            <span className="flex items-center gap-3">
                <Meter value={value} max={max} />
                <span className="w-10 shrink-0 text-end font-medium text-neutral-900">
                    {fmtNumber(value)}
                </span>
            </span>
        </TableCell>
    );
}

// ── Sub-stage table row ────────────────────────────────────────────────

/** A sub-status row under an expanded stage: indented, lighter, drills to that sub-status. */
function SubStageRow({
    sub,
    maxEntered,
    onClick,
}: {
    sub: FunnelSubStage;
    maxEntered: number;
    onClick: () => void;
}) {
    const rate = sub.advanced_rate ?? null;
    return (
        <TableRow
            className="group cursor-pointer bg-neutral-50"
            onClick={onClick}
        >
            <TableCell>
                <span className="flex items-center gap-2 ps-8">
                    {/* Catalog colour from API — isolated dynamic style. */}
                    <span
                        className={cn('size-2 shrink-0 rounded-sm', !sub.color && 'bg-primary-300')}
                        style={sub.color ? { backgroundColor: sub.color } : undefined}
                    />
                    <span className="text-neutral-700">{sub.label || sub.status_key}</span>
                    <CaretRight
                        size={12}
                        className="text-neutral-300 transition-colors group-hover:text-neutral-500"
                    />
                </span>
            </TableCell>
            <EnteredCell value={sub.entered ?? 0} max={maxEntered} />
            <TableCell className="text-end">
                {fmtNumber(sub.current_stock)}
            </TableCell>
            <TableCell className="text-end">
                {fmtDays(sub.median_days_in_stage)}
            </TableCell>
            <TableCell className={cn('text-end', rate == null ? 'text-neutral-500' : 'text-neutral-800')}>
                {fmtPct(rate)}
            </TableCell>
            <TableCell className="text-end">
                {sub.regressed == null ? '—' : fmtNumber(sub.regressed)}
            </TableCell>
        </TableRow>
    );
}
