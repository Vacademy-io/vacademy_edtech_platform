/**
 * Reports Center — Overview tab: "Why leads are lost".
 *
 * Breaks a stage (Lost by default) down by the sub-status picked under it — the loss reason —
 * from GET /v1/reports/loss-reasons, scoped by the same filters as the rest of the Overview.
 * Left: one bar per reason (count + % of the stage) plus a muted "No reason given" bar.
 * Right: the same split per counsellor / source / campaign, with a "% no reason" column that
 * flags counsellors closing leads without picking a reason (data discipline).
 * Any stage with sub-statuses can be picked, so it doubles as a breakdown of any stage.
 */
import { useMemo, useState, type ReactNode } from 'react';
import type { TFunction } from 'i18next';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { CaretRight, GearSix, Warning, XCircle } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Skeleton } from '@/components/ui/skeleton';
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { cn } from '@/lib/utils';
import { buildStatusTree, useLeadStatuses } from '@/hooks/use-lead-statuses';
import {
    fetchLossReasons,
    lossReasonsQueryKey,
    type LossReasonsGroupBy,
    type LossReasonsReport,
} from '../-services/get-loss-reasons';
import { EmptyHint, ReportErrorState, ReportSection, fmtNumber, type ReportTabProps } from './report-shared';

const NS = 'audienceManagerOverviewTab';
const DEFAULT_STAGE_KEY = 'LOST';
/** Reasons that get their own column in the breakdown table; the rest fold into "Other". */
const TOP_REASON_COLUMNS = 3;
/** Breakdown rows shown before "Show all". */
const ROWS_COLLAPSED = 8;
/** Above this share of leads with no reason, a row is flagged. */
const NO_REASON_WARN_PCT = 30;

type DimensionGroupBy = Exclude<LossReasonsGroupBy, 'NONE'>;
const GROUP_BY_OPTIONS: DimensionGroupBy[] = ['COUNSELLOR', 'SOURCE', 'AUDIENCE'];

type LossReasonsCardProps = Pick<
    ReportTabProps,
    'instituteId' | 'fromDate' | 'toDate' | 'teamId' | 'counsellorUserId' | 'audienceId'
> & {
    /** Drill-through to the leads list for one reason (a sub-status key). */
    onSelectStatus?: (statusKey: string) => void;
};

export function LossReasonsCard({
    instituteId,
    fromDate,
    toDate,
    teamId,
    counsellorUserId,
    audienceId,
    onSelectStatus,
}: LossReasonsCardProps) {
    const { t } = useTranslation(NS);
    const navigate = useNavigate();
    const { statuses, isLoading: catalogLoading } = useLeadStatuses({ includeInactive: true });
    const [pickedStage, setPickedStage] = useState<string | undefined>();
    const [groupBy, setGroupBy] = useState<DimensionGroupBy>('COUNSELLOR');

    // Stages that have at least one live sub-status — the only ones with "reasons" to show.
    const stageOptions = useMemo(
        () =>
            buildStatusTree(statuses.filter((s) => s.is_active !== false))
                .filter((node) => node.children.length > 0)
                .map((node) => node.status),
        [statuses]
    );
    const stageKey = pickedStage ?? DEFAULT_STAGE_KEY;
    const stageHasReasons = stageOptions.some((s) => s.status_key === stageKey);
    const stageLabel =
        statuses.find((s) => s.status_key === stageKey && !s.parent_id)?.label ?? stageKey;

    const params = {
        instituteId,
        fromDate,
        toDate,
        teamId,
        counsellorUserId,
        audienceId,
        groupBy,
        stageKey,
    };
    const query = useQuery({
        queryKey: lossReasonsQueryKey(params),
        queryFn: () => fetchLossReasons(params),
        enabled: !!instituteId && stageHasReasons,
        staleTime: 60_000,
        retry: false,
        placeholderData: keepPreviousData,
    });

    const title =
        stageKey === DEFAULT_STAGE_KEY
            ? t('lossReasons.title', { defaultValue: 'Why leads are lost' })
            : t('lossReasons.stageTitle', {
                  defaultValue: 'Why leads are in {{stage}}',
                  stage: stageLabel,
              });

    const stagePicker =
        stageOptions.length > 1 || (stageOptions.length === 1 && !stageHasReasons) ? (
            <Select value={stageKey} onValueChange={setPickedStage}>
                <SelectTrigger
                    className="h-9 w-44 bg-white"
                    aria-label={t('lossReasons.stagePickerAria', {
                        defaultValue: 'Stage to break down',
                    })}
                >
                    <SelectValue />
                </SelectTrigger>
                <SelectContent>
                    {!stageHasReasons && (
                        <SelectItem value={stageKey} disabled>
                            {stageLabel}
                        </SelectItem>
                    )}
                    {stageOptions.map((s) => (
                        <SelectItem key={s.id} value={s.status_key}>
                            {s.label}
                        </SelectItem>
                    ))}
                </SelectContent>
            </Select>
        ) : null;

    let body: ReactNode;
    if (catalogLoading || (stageHasReasons && query.isLoading)) {
        body = <LossReasonsSkeleton />;
    } else if (!stageHasReasons) {
        body = (
            <div className="flex flex-col items-center gap-3 px-4 py-8 text-center">
                <span className="flex size-12 items-center justify-center rounded-full bg-neutral-100 text-neutral-500">
                    <XCircle size={24} />
                </span>
                <div className="flex max-w-md flex-col gap-1">
                    <p className="text-body font-semibold text-neutral-800">
                        {t('lossReasons.empty.title', {
                            defaultValue: 'Track why leads are lost',
                        })}
                    </p>
                    <p className="text-caption text-neutral-500">
                        {t('lossReasons.empty.body', {
                            defaultValue:
                                'Add loss reasons such as "Fees too high" or "Joined elsewhere" as sub-statuses under Lost. Counsellors pick one when they close a lead, and this report shows which reasons cost you the most.',
                        })}
                    </p>
                </div>
                <MyButton
                    buttonType="secondary"
                    scale="medium"
                    onClick={() =>
                        navigate({ to: '/settings', search: { selectedTab: 'leadSettings' } })
                    }
                >
                    <GearSix size={16} />
                    {t('lossReasons.empty.cta', { defaultValue: 'Add loss reasons' })}
                </MyButton>
            </div>
        );
    } else if (query.isError) {
        body = <ReportErrorState error={query.error} onRetry={() => query.refetch()} />;
    } else if (!query.data || query.data.total === 0) {
        body = (
            <EmptyHint
                message={t('lossReasons.noLeads', {
                    defaultValue: 'No leads in {{stage}} for these filters.',
                    stage: stageLabel,
                })}
            />
        );
    } else {
        body = (
            <div className="grid grid-cols-1 gap-6 2xl:grid-cols-5">
                <ReasonBars
                    report={query.data}
                    onSelectStatus={onSelectStatus}
                    className="2xl:col-span-2"
                />
                <div
                    className={cn(
                        'flex min-w-0 flex-col gap-3 2xl:col-span-3',
                        query.isFetching && 'opacity-60 transition-opacity'
                    )}
                >
                    <Tabs value={groupBy} onValueChange={(v) => setGroupBy(v as DimensionGroupBy)}>
                        <TabsList>
                            {GROUP_BY_OPTIONS.map((g) => (
                                <TabsTrigger key={g} value={g}>
                                    {groupByLabel(t, g)}
                                </TabsTrigger>
                            ))}
                        </TabsList>
                    </Tabs>
                    <BreakdownTable report={query.data} groupBy={groupBy} />
                </div>
            </div>
        );
    }

    return (
        <ReportSection title={title} icon={<XCircle size={18} />} actions={stagePicker}>
            {body}
        </ReportSection>
    );
}

// ── Reasons bar list ───────────────────────────────────────────────────

function ReasonBars({
    report,
    onSelectStatus,
    className,
}: {
    report: LossReasonsReport;
    onSelectStatus?: (statusKey: string) => void;
    className?: string;
}) {
    const { t } = useTranslation(NS);
    const reasons = useMemo(
        () => [...report.reasons].filter((r) => r.count > 0).sort((a, b) => b.count - a.count),
        [report.reasons]
    );
    const withReason = report.total - report.no_reason;
    return (
        <div className={cn('flex min-w-0 flex-col gap-3', className)}>
            <p className="text-caption text-neutral-500">
                {t('lossReasons.summary', {
                    defaultValue: '{{total}} leads · {{pct}} with a reason',
                    total: fmtNumber(report.total),
                    pct: pctOf(withReason, report.total),
                })}
            </p>
            <ul className="flex flex-col gap-2">
                {reasons.map((r) => (
                    <li key={r.status_key}>
                        <ReasonBar
                            label={r.label || r.status_key}
                            count={r.count}
                            total={report.total}
                            color={r.color}
                            onClick={onSelectStatus ? () => onSelectStatus(r.status_key) : undefined}
                        />
                    </li>
                ))}
                {report.no_reason > 0 && (
                    <li>
                        <ReasonBar
                            label={t('lossReasons.noReason', { defaultValue: 'No reason given' })}
                            count={report.no_reason}
                            total={report.total}
                            muted
                        />
                    </li>
                )}
            </ul>
        </div>
    );
}

function ReasonBar({
    label,
    count,
    total,
    color,
    muted,
    onClick,
}: {
    label: string;
    count: number;
    total: number;
    color?: string | null;
    muted?: boolean;
    onClick?: () => void;
}) {
    const pct = total > 0 ? Math.min(100, (count / total) * 100) : 0;
    const content = (
        <>
            <div className="flex items-center justify-between gap-3">
                <span
                    className={cn(
                        'truncate text-body',
                        muted ? 'italic text-neutral-500' : 'text-neutral-800'
                    )}
                    title={label}
                >
                    {label}
                </span>
                <span className="flex shrink-0 items-center gap-2 tabular-nums">
                    <span className="text-body font-semibold text-neutral-900">
                        {fmtNumber(count)}
                    </span>
                    <span className="w-12 text-end text-caption text-neutral-500">
                        {pct.toFixed(1)}%
                    </span>
                    {onClick && (
                        <CaretRight
                            size={12}
                            className="text-neutral-300 transition-colors group-hover:text-neutral-500"
                        />
                    )}
                </span>
            </div>
            <div className="relative h-2 w-full overflow-hidden rounded-full bg-neutral-100">
                {color && !muted ? (
                    /* Per-institute catalog colour + dynamic width — isolated inline style. */
                    <div
                        className="absolute inset-y-0 start-0 rounded-full"
                        style={{ width: `${pct}%`, backgroundColor: color }}
                    />
                ) : (
                    <div
                        className={cn(
                            'absolute inset-y-0 start-0 rounded-full',
                            muted ? 'bg-neutral-300' : 'bg-danger-400'
                        )}
                        style={{ width: `${pct}%` }}
                    />
                )}
            </div>
        </>
    );
    if (!onClick) return <div className="flex flex-col gap-1.5 px-1.5 py-1">{content}</div>;
    return (
        <button
            type="button"
            onClick={onClick}
            className="group flex w-full flex-col gap-1.5 rounded-md px-1.5 py-1 text-start hover:bg-neutral-50"
        >
            {content}
        </button>
    );
}

// ── Per-dimension breakdown table ──────────────────────────────────────

interface PivotRow {
    id: string;
    label: string;
    byReason: Record<string, number>;
    other: number;
    noReason: number;
    total: number;
}

function BreakdownTable({
    report,
    groupBy,
}: {
    report: LossReasonsReport;
    groupBy: DimensionGroupBy;
}) {
    const { t } = useTranslation(NS);
    const [expanded, setExpanded] = useState(false);

    const { columns, hasOther, rows } = useMemo(() => {
        const ranked = [...report.reasons]
            .filter((r) => r.count > 0)
            .sort((a, b) => b.count - a.count);
        const cols = ranked.slice(0, TOP_REASON_COLUMNS);
        const colKeys = new Set(cols.map((c) => c.status_key));
        const byId = new Map<string, PivotRow>();
        for (const b of report.breakdown) {
            let row = byId.get(b.dimension_id);
            if (!row) {
                row = {
                    id: b.dimension_id,
                    label: b.dimension_label || b.dimension_id,
                    byReason: {},
                    other: 0,
                    noReason: 0,
                    total: 0,
                };
                byId.set(b.dimension_id, row);
            }
            const n = Number(b.count) || 0;
            row.total += n;
            if (b.status_key === report.stage_key) row.noReason += n;
            else if (colKeys.has(b.status_key))
                row.byReason[b.status_key] = (row.byReason[b.status_key] ?? 0) + n;
            else row.other += n;
        }
        const sorted = [...byId.values()]
            .filter((r) => r.total > 0)
            .sort((a, b) => b.total - a.total || a.label.localeCompare(b.label));
        return {
            columns: cols,
            hasOther: ranked.length > cols.length || sorted.some((r) => r.other > 0),
            rows: sorted,
        };
    }, [report]);

    if (rows.length === 0) {
        return (
            <EmptyHint
                message={t('lossReasons.noBreakdown', {
                    defaultValue: 'Nothing to break down for these filters.',
                })}
            />
        );
    }

    const shown = expanded ? rows : rows.slice(0, ROWS_COLLAPSED);
    const cell = 'whitespace-nowrap py-2.5 ps-4 text-end tabular-nums';

    return (
        <div className="flex flex-col gap-2">
            <div className="overflow-x-auto">
                <table className="w-full text-body">
                    <thead>
                        <tr className="border-b border-neutral-200 text-start text-caption font-semibold uppercase tracking-wide text-neutral-600">
                            <th className="whitespace-nowrap py-2 pe-3 text-start">
                                {dimensionHeader(t, groupBy)}
                            </th>
                            {columns.map((c) => (
                                <th
                                    key={c.status_key}
                                    title={c.label || c.status_key}
                                    // Reason labels are long ("Timing or location does not suit"): let
                                    // them wrap so the "% no reason" column stays on screen.
                                    className="max-w-40 py-2 ps-4 text-end align-bottom font-medium normal-case leading-tight text-neutral-700"
                                >
                                    <span className="inline">
                                        {/* Catalog colour from API — isolated dynamic style. */}
                                        <span
                                            className={cn(
                                                // Inline with the label so it stays beside the first word when the header wraps.
                                                'me-1.5 inline-block size-2.5 rounded-sm align-baseline',
                                                !c.color && 'bg-danger-400'
                                            )}
                                            style={c.color ? { backgroundColor: c.color } : undefined}
                                        />
                                        {c.label || c.status_key}
                                    </span>
                                </th>
                            ))}
                            {hasOther && (
                                <th className="whitespace-nowrap py-2 ps-4 text-end font-medium normal-case text-neutral-700">
                                    {t('lossReasons.table.other', { defaultValue: 'Other' })}
                                </th>
                            )}
                            <th className="whitespace-nowrap py-2 ps-4 text-end font-medium normal-case text-neutral-500">
                                {t('lossReasons.table.noReason', { defaultValue: 'No reason' })}
                            </th>
                            <th className="whitespace-nowrap py-2 ps-4 text-end">
                                {t('lossReasons.table.total', { defaultValue: 'Total' })}
                            </th>
                            <th className="whitespace-nowrap py-2 ps-4 text-end">
                                {t('lossReasons.table.noReasonPct', {
                                    defaultValue: '% no reason',
                                })}
                            </th>
                        </tr>
                    </thead>
                    <tbody>
                        {shown.map((r) => {
                            const noPct = r.total > 0 ? (r.noReason / r.total) * 100 : 0;
                            const flagged = noPct > NO_REASON_WARN_PCT;
                            return (
                                <tr
                                    key={r.id}
                                    className="border-b border-neutral-100 last:border-0 hover:bg-neutral-50"
                                >
                                    <td className="max-w-56 truncate py-2.5 pe-3 font-medium text-neutral-900" title={r.label}>
                                        {r.label}
                                    </td>
                                    {columns.map((c) => (
                                        <CountTd key={c.status_key} value={r.byReason[c.status_key] ?? 0} />
                                    ))}
                                    {hasOther && <CountTd value={r.other} />}
                                    <CountTd value={r.noReason} />
                                    <td className={cn(cell, 'font-semibold text-neutral-900')}>
                                        {fmtNumber(r.total)}
                                    </td>
                                    <td
                                        className={cn(
                                            cell,
                                            flagged
                                                ? 'font-semibold text-warning-700'
                                                : 'text-neutral-600'
                                        )}
                                    >
                                        <span className="inline-flex items-center justify-end gap-1">
                                            {flagged && <Warning size={12} weight="fill" />}
                                            {noPct.toFixed(0)}%
                                        </span>
                                    </td>
                                </tr>
                            );
                        })}
                    </tbody>
                </table>
            </div>
            <div className="flex flex-wrap items-center justify-between gap-2">
                <p className="text-caption text-neutral-500">
                    {t('lossReasons.table.footnote', {
                        defaultValue:
                            'Rows above {{pct}}% no reason are flagged: leads closed without picking a reason.',
                        pct: NO_REASON_WARN_PCT,
                    })}
                </p>
                {rows.length > ROWS_COLLAPSED && (
                    <button
                        type="button"
                        onClick={() => setExpanded((v) => !v)}
                        className="text-caption font-medium text-primary-600 hover:text-primary-700"
                    >
                        {expanded
                            ? t('lossReasons.table.showLess', { defaultValue: 'Show less' })
                            : t('lossReasons.table.showAll', {
                                  defaultValue: 'Show all {{count}}',
                                  count: rows.length,
                              })}
                    </button>
                )}
            </div>
        </div>
    );
}

function CountTd({ value }: { value: number }) {
    return (
        <td
            className={cn(
                'whitespace-nowrap py-2.5 ps-4 text-end tabular-nums',
                value > 0 ? 'text-neutral-800' : 'text-neutral-300'
            )}
        >
            {value > 0 ? fmtNumber(value) : 0}
        </td>
    );
}

function LossReasonsSkeleton() {
    return (
        <div className="grid grid-cols-1 gap-6 2xl:grid-cols-5" aria-busy="true">
            <div className="flex flex-col gap-3 2xl:col-span-2">
                {[0, 1, 2, 3, 4].map((i) => (
                    <div key={i} className="flex flex-col gap-1.5">
                        <Skeleton className="h-4 w-2/3" />
                        <Skeleton className="h-2 w-full" />
                    </div>
                ))}
            </div>
            <div className="flex flex-col gap-2 2xl:col-span-3">
                <Skeleton className="h-9 w-72" />
                {[0, 1, 2, 3].map((i) => (
                    <Skeleton key={i} className="h-8 w-full" />
                ))}
            </div>
        </div>
    );
}

// ── Helpers ────────────────────────────────────────────────────────────

type TFn = TFunction;

function groupByLabel(t: TFn, g: DimensionGroupBy): string {
    if (g === 'COUNSELLOR')
        return t('lossReasons.groupBy.counsellor', { defaultValue: 'By counsellor' });
    if (g === 'SOURCE') return t('lossReasons.groupBy.source', { defaultValue: 'By source' });
    return t('lossReasons.groupBy.campaign', { defaultValue: 'By campaign' });
}

function dimensionHeader(t: TFn, g: DimensionGroupBy): string {
    if (g === 'COUNSELLOR')
        return t('lossReasons.table.counsellor', { defaultValue: 'Counsellor' });
    if (g === 'SOURCE') return t('lossReasons.table.source', { defaultValue: 'Source' });
    return t('lossReasons.table.campaign', { defaultValue: 'Campaign' });
}

function pctOf(part: number, whole: number): string {
    return whole > 0 ? `${((part / whole) * 100).toFixed(0)}%` : '—';
}
