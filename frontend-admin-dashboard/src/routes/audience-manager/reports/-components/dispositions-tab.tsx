/**
 * Reports Center — Dispositions tab.
 *
 * Post-call disposition reporting from GET /v1/reports/dispositions, in three
 * matrices keyed by actor (counsellor / the synthetic SYSTEM workflow):
 *
 *   1. Current status by counsellor — rows = counsellors (plus "Unassigned"
 *      for admins), columns = the active status catalog, cells = the leads
 *      RECEIVED in the date range that CURRENTLY hold that status ("of this
 *      month's leads: 10 New, 5 Converted"). Trailing "No status" + Total.
 *   2. Status changes by counsellor — rows = actors (sorted by total changes
 *      desc), columns = the active status catalog (colour-chip headers from
 *      the per-institute colours), cells = transition counts into each status
 *      (0 dimmed), plus a trailing Total column.
 *   3. Call outcomes by counsellor — rows = actors, columns = the distinct
 *      CALL_STATUS outcomes present across the window, cells = call counts.
 *
 * Read-only; all matrices export the rows already loaded to CSV.
 */
import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import {
    ArrowsLeftRight,
    ChartBarHorizontal,
    ListBullets,
    Phone,
    TreeStructure,
} from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import {
    hasHierarchy,
    rollUpByStage,
    statusPathLabel,
    useLeadStatuses,
    type LeadStatus,
    type StatusRollupRow,
} from '@/hooks/use-lead-statuses';
import {
    fetchDispositions,
    dispositionsQueryKey,
    type DispositionActorRow,
    type DispositionCallOutcomeRow,
    type DispositionCurrentStatusRow,
    type DispositionStatusMeta,
} from '../-services/get-crm-reports';
import {
    EmptyHint,
    ExportWithColumnPickerButton,
    ReportErrorState,
    ReportSection,
    ReportTabSkeleton,
    fmtNumber,
    type ReportTabProps,
} from './report-shared';

export function DispositionsTab({
    instituteId,
    fromDate,
    toDate,
    teamId,
    counsellorUserId,
    audienceId,
}: ReportTabProps) {
    const { t } = useTranslation('audienceManagerDispositionsTab');
    const params = { instituteId, fromDate, toDate, teamId, counsellorUserId, audienceId };

    const query = useQuery({
        queryKey: dispositionsQueryKey(params),
        queryFn: () => fetchDispositions(params),
        enabled: !!instituteId,
        staleTime: 60_000,
        retry: false,
    });

    // Active status catalog = the stable column set for the status matrix.
    const statuses = query.data?.statuses ?? [];
    // Full catalog incl. retired rows: with stages, the matrices group columns by stage.
    const { statuses: catalog } = useLeadStatuses({ includeInactive: true });
    const grouped = hasHierarchy(catalog);
    const [showSubStatuses, setShowSubStatuses] = useState(false);

    // Actors sorted by total status changes desc (name tiebreaker).
    const statusRows = useMemo(() => {
        const rows = [...(query.data?.rows ?? [])];
        rows.sort((a, b) => {
            if (b.total_changes !== a.total_changes) return b.total_changes - a.total_changes;
            return actorName(a).localeCompare(actorName(b));
        });
        return rows;
    }, [query.data]);

    // Distinct CALL_STATUS keys present across all actors, stable-sorted, form
    // the call-outcome matrix columns.
    const outcomeKeys = useMemo(() => {
        const set = new Set<string>();
        for (const row of query.data?.call_outcomes ?? []) {
            for (const key of Object.keys(row.outcomes)) set.add(key);
        }
        return [...set].sort((a, b) => a.localeCompare(b));
    }, [query.data]);

    const outcomeRows = useMemo(() => {
        const rows = [...(query.data?.call_outcomes ?? [])];
        rows.sort((a, b) => outcomeTotal(b) - outcomeTotal(a) || actorName(a).localeCompare(actorName(b)));
        return rows;
    }, [query.data]);

    // In-window leads per counsellor × current status, biggest book first.
    const currentStatusRows = useMemo(() => {
        const rows = [...(query.data?.current_status_rows ?? [])];
        rows.sort((a, b) => b.total_leads - a.total_leads || actorName(a).localeCompare(actorName(b)));
        return rows;
    }, [query.data]);

    // On screen, a status column nobody holds (or moved into) is just a column of zeros
    // that pushes the table sideways; hide it there. The CSV export keeps every status.
    const currentStatusCols = useMemo(
        () =>
            statuses.filter((s) =>
                currentStatusRows.some((r) => (r.statuses[s.status_key] ?? 0) > 0)
            ),
        [statuses, currentStatusRows]
    );
    const statusChangeCols = useMemo(
        () => statuses.filter((s) => statusRows.some((r) => (r.changes[s.status_key] ?? 0) > 0)),
        [statuses, statusRows]
    );

    // Stage-grouped column models (only used when the institute has sub-statuses).
    const currentStatusMatrix = useMemo(
        () =>
            grouped
                ? buildStageMatrix(
                      currentStatusRows.map((r) => ({ id: r.user_id, counts: r.statuses })),
                      catalog,
                      statuses
                  )
                : null,
        [grouped, currentStatusRows, catalog, statuses]
    );
    const statusChangeMatrix = useMemo(
        () =>
            grouped
                ? buildStageMatrix(
                      statusRows.map((r) => ({ id: r.user_id, counts: r.changes })),
                      catalog,
                      statuses
                  )
                : null,
        [grouped, statusRows, catalog, statuses]
    );

    if (query.isLoading) return <ReportTabSkeleton />;
    if (query.isError) {
        return <ReportErrorState error={query.error} onRetry={() => query.refetch()} />;
    }

    // CSV keeps one column per status; with stages, sub-statuses read "Stage > Sub"
    // (Excel garbles the arrow the screen uses).
    const catalogByKey = new Map(catalog.map((c) => [c.status_key, c]));
    const exportLabel = (s: DispositionStatusMeta) => {
        const entry = grouped ? catalogByKey.get(s.status_key) : undefined;
        return entry ? statusPathLabel(entry, catalog).replace(' › ', ' > ') : s.label || s.status_key;
    };

    const subStatusToggle = grouped ? (
        <button
            type="button"
            onClick={() => setShowSubStatuses((v) => !v)}
            aria-pressed={showSubStatuses}
            className="inline-flex items-center gap-1.5 rounded-md px-2 py-1 text-caption font-medium text-primary-600 hover:bg-primary-50 hover:text-primary-700"
        >
            {showSubStatuses ? <ListBullets size={14} /> : <TreeStructure size={14} />}
            {showSubStatuses
                ? t('table.showStagesOnly', { defaultValue: 'Stages only' })
                : t('table.showSubStatuses', { defaultValue: 'Show sub-statuses' })}
        </button>
    ) : null;

    const getStatusExportData = () => {
        const dataRows = statusRows.map((r) => {
            const cols = statuses.map((s) => r.changes[s.status_key] ?? 0);
            const total = cols.reduce((sum, n) => sum + n, 0);
            return [actorName(r), ...cols, total, r.pending_count ?? 0];
        });
        const footerCols = statuses.map((_, si) =>
            dataRows.reduce((sum, row) => sum + ((row[si + 1] as number) ?? 0), 0)
        );
        const footerTotal = footerCols.reduce((sum, n) => sum + n, 0);
        const footerPending = dataRows.reduce(
            (sum, row) => sum + ((row[row.length - 1] as number) ?? 0),
            0
        );
        return {
            headers: [
                t('table.counsellor'),
                ...statuses.map(exportLabel),
                t('table.total'),
                t('table.pending'),
            ],
            rows: [
                ...dataRows,
                [t('table.totalRowLabel'), ...footerCols, footerTotal, footerPending],
            ],
        };
    };

    const getCurrentStatusExportData = () => {
        const dataRows = currentStatusRows.map((r) => [
            actorName(r),
            ...statuses.map((s) => r.statuses[s.status_key] ?? 0),
            r.no_status_count ?? 0,
            r.total_leads,
        ]);
        const footerCols = statuses.map((_, si) =>
            dataRows.reduce((sum, row) => sum + ((row[si + 1] as number) ?? 0), 0)
        );
        const footerNoStatus = dataRows.reduce(
            (sum, row) => sum + ((row[row.length - 2] as number) ?? 0),
            0
        );
        const footerTotal = dataRows.reduce(
            (sum, row) => sum + ((row[row.length - 1] as number) ?? 0),
            0
        );
        return {
            headers: [
                t('table.counsellor'),
                ...statuses.map(exportLabel),
                t('table.noStatus'),
                t('table.totalLeads'),
            ],
            rows: [
                ...dataRows,
                [t('table.totalRowLabel'), ...footerCols, footerNoStatus, footerTotal],
            ],
        };
    };

    const getOutcomeExportData = () => {
        const dataRows = outcomeRows.map((r) => [
            actorName(r),
            ...outcomeKeys.map((k) => r.outcomes[k] ?? 0),
            outcomeTotal(r),
        ]);
        const footerCols = outcomeKeys.map((_, ki) =>
            dataRows.reduce((sum, row) => sum + ((row[ki + 1] as number) ?? 0), 0)
        );
        const footerTotal = footerCols.reduce((sum, n) => sum + n, 0);
        return {
            headers: [t('table.counsellor'), ...outcomeKeys.map(outcomeLabel), t('table.total')],
            rows: [...dataRows, [t('table.totalRowLabel'), ...footerCols, footerTotal]],
        };
    };

    return (
        <div className="flex flex-col gap-6">
            {/* ── Current status by counsellor (in-window cohort) ─────────── */}
            <ReportSection
                title={t('sections.currentStatus.title')}
                icon={<ChartBarHorizontal size={18} />}
                actions={
                    <div className="flex items-center gap-2">
                        {subStatusToggle}
                        <ExportWithColumnPickerButton
                            filename={`dispositions-current-status_${fromDate}_${toDate}.csv`}
                            disabled={currentStatusRows.length === 0 || statuses.length === 0}
                            getHeadersAndRows={getCurrentStatusExportData}
                        />
                    </div>
                }
            >
                {currentStatusRows.length === 0 || statuses.length === 0 ? (
                    <EmptyHint message={t('sections.currentStatus.emptyHint')} />
                ) : (
                    <>
                        <div className="overflow-x-auto">
                            <table className="w-full text-sm">
                                {currentStatusMatrix ? (
                                    <StageMatrixHead
                                        stages={currentStatusMatrix.stages}
                                        expanded={showSubStatuses}
                                        firstLabel={t('table.counsellor')}
                                        bareLabel={t('table.noSubStatus', {
                                            defaultValue: 'No sub-status',
                                        })}
                                        trailing={[
                                            {
                                                key: 'no-status',
                                                label: t('table.noStatus'),
                                                className: 'ps-3 text-end text-warning-600',
                                            },
                                            {
                                                key: 'total',
                                                label: t('table.total'),
                                                className: 'ps-3 text-end',
                                            },
                                        ]}
                                    />
                                ) : (
                                <thead>
                                    <tr className="border-b border-neutral-200 text-left text-xs font-semibold uppercase tracking-wide text-neutral-600 whitespace-nowrap">
                                        <th className="sticky left-0 z-10 bg-white py-2 pr-3 text-left">
                                            {t('table.counsellor')}
                                        </th>
                                        {currentStatusCols.map((s) => (
                                            <StatusHeaderCell key={s.status_key} status={s} />
                                        ))}
                                        <th className="whitespace-nowrap py-2.5 pl-3 text-right text-warning-600">
                                            {t('table.noStatus')}
                                        </th>
                                        <th className="whitespace-nowrap py-2.5 ps-3 text-end">{t('table.total')}</th>
                                    </tr>
                                </thead>
                                )}
                                <tbody>
                                    {currentStatusRows.map((r) => (
                                        <tr
                                            key={r.user_id}
                                            className="border-b border-neutral-100 last:border-0 hover:bg-neutral-50"
                                        >
                                            <td className="sticky left-0 z-10 min-w-48 bg-white py-3 pr-3 font-medium text-neutral-900">
                                                {actorName(r)}
                                            </td>
                                            {currentStatusMatrix ? (
                                                <StageMatrixCells
                                                    stages={currentStatusMatrix.stages}
                                                    expanded={showSubStatuses}
                                                    rollup={currentStatusMatrix.byRow.get(r.user_id)}
                                                    counts={r.statuses}
                                                />
                                            ) : (
                                                currentStatusCols.map((s) => (
                                                    <CountCell
                                                        key={s.status_key}
                                                        value={r.statuses[s.status_key] ?? 0}
                                                    />
                                                ))
                                            )}
                                            <td
                                                className={cn(
                                                    'py-3 pl-3 text-right tabular-nums font-semibold',
                                                    (r.no_status_count ?? 0) > 0
                                                        ? 'text-warning-600'
                                                        : 'text-neutral-300'
                                                )}
                                            >
                                                {r.no_status_count ?? 0}
                                            </td>
                                            <td className="py-3 pl-3 text-right font-semibold text-neutral-900">
                                                {fmtNumber(r.total_leads)}
                                            </td>
                                        </tr>
                                    ))}
                                </tbody>
                            </table>
                        </div>
                        <p className="text-xs text-neutral-500">
                            {t('sections.currentStatus.description')}{' '}
                            {!currentStatusMatrix &&
                                currentStatusCols.length < statuses.length &&
                                t('table.emptyStatusesHidden', {
                                    count: statuses.length - currentStatusCols.length,
                                })}
                        </p>
                    </>
                )}
            </ReportSection>

            {/* ── Status changes by counsellor ────────────────────────────── */}
            <ReportSection
                title={t('sections.statusChanges.title')}
                icon={<ArrowsLeftRight size={18} />}
                actions={
                    <div className="flex items-center gap-2">
                        {subStatusToggle}
                        <ExportWithColumnPickerButton
                            filename={`dispositions-status-changes_${fromDate}_${toDate}.csv`}
                            disabled={statusRows.length === 0 || statuses.length === 0}
                            getHeadersAndRows={getStatusExportData}
                        />
                    </div>
                }
            >
                {statusRows.length === 0 || statuses.length === 0 ? (
                    <EmptyHint message={t('sections.statusChanges.emptyHint')} />
                ) : (
                    <>
                        <div className="overflow-x-auto">
                            <table className="w-full text-sm">
                                {statusChangeMatrix ? (
                                    <StageMatrixHead
                                        stages={statusChangeMatrix.stages}
                                        expanded={showSubStatuses}
                                        firstLabel={t('table.counsellor')}
                                        bareLabel={t('table.noSubStatus', {
                                            defaultValue: 'No sub-status',
                                        })}
                                        trailing={[
                                            {
                                                key: 'total',
                                                label: t('table.total'),
                                                className: 'ps-3 text-end',
                                            },
                                            {
                                                key: 'pending',
                                                label: t('table.pending'),
                                                className: 'ps-3 text-end text-warning-600',
                                            },
                                        ]}
                                    />
                                ) : (
                                <thead>
                                    <tr className="border-b border-neutral-200 text-left text-xs font-semibold uppercase tracking-wide text-neutral-600 whitespace-nowrap">
                                        <th className="sticky left-0 z-10 bg-white py-2 pr-3 text-left">
                                            {t('table.counsellor')}
                                        </th>
                                        {statusChangeCols.map((s) => (
                                            <StatusHeaderCell key={s.status_key} status={s} />
                                        ))}
                                        <th className="whitespace-nowrap py-2.5 ps-3 text-end">{t('table.total')}</th>
                                        <th className="whitespace-nowrap py-2.5 pl-3 text-right text-warning-600">
                                            {t('table.pending')}
                                        </th>
                                    </tr>
                                </thead>
                                )}
                                <tbody>
                                    {statusRows.map((r) => (
                                        <tr
                                            key={r.user_id}
                                            className="border-b border-neutral-100 last:border-0 hover:bg-neutral-50"
                                        >
                                            <td className="sticky left-0 z-10 min-w-48 bg-white py-3 pr-3 font-medium text-neutral-900">
                                                {actorName(r)}
                                            </td>
                                            {statusChangeMatrix ? (
                                                <StageMatrixCells
                                                    stages={statusChangeMatrix.stages}
                                                    expanded={showSubStatuses}
                                                    rollup={statusChangeMatrix.byRow.get(r.user_id)}
                                                    counts={r.changes}
                                                />
                                            ) : (
                                                statusChangeCols.map((s) => (
                                                    <CountCell
                                                        key={s.status_key}
                                                        value={r.changes[s.status_key] ?? 0}
                                                    />
                                                ))
                                            )}
                                            <td className="py-3 pl-3 text-right font-semibold text-neutral-900">
                                                {fmtNumber(r.total_changes)}
                                            </td>
                                            <td
                                                className={cn(
                                                    'py-3 pl-3 text-right tabular-nums font-semibold',
                                                    (r.pending_count ?? 0) > 0
                                                        ? 'text-warning-600'
                                                        : 'text-neutral-300'
                                                )}
                                            >
                                                {r.pending_count ?? 0}
                                            </td>
                                        </tr>
                                    ))}
                                </tbody>
                            </table>
                        </div>
                        <p className="text-xs text-neutral-500">
                            {t('sections.statusChanges.description')}{' '}
                            {!statusChangeMatrix &&
                                statusChangeCols.length < statuses.length &&
                                t('table.emptyStatusesHidden', {
                                    count: statuses.length - statusChangeCols.length,
                                })}
                        </p>
                    </>
                )}
            </ReportSection>

            {/* ── Call outcomes by counsellor ─────────────────────────────── */}
            <ReportSection
                title={t('sections.callOutcomes.title')}
                icon={<Phone size={18} />}
                actions={
                    <ExportWithColumnPickerButton
                        filename={`dispositions-call-outcomes_${fromDate}_${toDate}.csv`}
                        disabled={outcomeRows.length === 0 || outcomeKeys.length === 0}
                        getHeadersAndRows={getOutcomeExportData}
                    />
                }
            >
                {outcomeRows.length === 0 || outcomeKeys.length === 0 ? (
                    <EmptyHint message={t('sections.callOutcomes.emptyHint')} />
                ) : (
                    <>
                        <div className="overflow-x-auto">
                            <table className="w-full text-sm">
                                <thead>
                                    <tr className="border-b border-neutral-200 text-left text-xs font-semibold uppercase tracking-wide text-neutral-600 whitespace-nowrap">
                                        <th className="sticky left-0 z-10 bg-white py-2 pr-3 text-left">
                                            {t('table.counsellor')}
                                        </th>
                                        {outcomeKeys.map((k) => (
                                            <th key={k} className="whitespace-nowrap py-2.5 pl-5 text-right">
                                                {outcomeLabel(k)}
                                            </th>
                                        ))}
                                        <th className="whitespace-nowrap py-2.5 ps-3 text-end">{t('table.total')}</th>
                                    </tr>
                                </thead>
                                <tbody>
                                    {outcomeRows.map((r) => (
                                        <tr
                                            key={r.user_id}
                                            className="border-b border-neutral-100 last:border-0 hover:bg-neutral-50"
                                        >
                                            <td className="sticky left-0 z-10 min-w-48 bg-white py-3 pr-3 font-medium text-neutral-900">
                                                {actorName(r)}
                                            </td>
                                            {outcomeKeys.map((k) => (
                                                <CountCell key={k} value={r.outcomes[k] ?? 0} />
                                            ))}
                                            <td className="py-3 pl-3 text-right font-semibold text-neutral-900">
                                                {fmtNumber(outcomeTotal(r))}
                                            </td>
                                        </tr>
                                    ))}
                                </tbody>
                            </table>
                        </div>
                        <p className="text-xs text-neutral-400">
                            {t('sections.callOutcomes.description')}
                        </p>
                    </>
                )}
            </ReportSection>
        </div>
    );
}

// ── Cells ──────────────────────────────────────────────────────────────

/** Colour-chip status header for the status matrix — catalog colour from API. */
function StatusHeaderCell({
    status,
    rowSpan,
    colSpan,
    className,
}: {
    status: DispositionStatusMeta;
    rowSpan?: number;
    colSpan?: number;
    className?: string;
}) {
    return (
        <th
            rowSpan={rowSpan}
            colSpan={colSpan}
            className={cn(
                'whitespace-nowrap py-2.5 ps-5 text-end font-medium normal-case text-neutral-500',
                className
            )}
        >
            <span className="inline-flex items-center justify-end gap-1.5">
                {/* Catalog colour from API — isolated dynamic style. */}
                <span
                    className={cn('size-2.5 shrink-0 rounded-sm', !status.color && 'bg-primary-500')}
                    style={status.color ? { backgroundColor: status.color } : undefined}
                />
                <span className="text-neutral-700">{status.label || status.status_key}</span>
            </span>
        </th>
    );
}

/** A numeric matrix cell — zero is dimmed so non-zero counts pop. */
function CountCell({ value }: { value: number }) {
    return (
        <td
            className={cn(
                'whitespace-nowrap py-3 pl-5 text-right tabular-nums',
                value > 0 ? 'text-neutral-800' : 'text-neutral-300'
            )}
        >
            {value > 0 ? fmtNumber(value) : 0}
        </td>
    );
}

// ── Stage-grouped matrix (institutes with sub-statuses) ────────────────

/** One leaf column under a stage: a sub-status, or the bare stage ("No sub-status"). */
interface StageMatrixLeaf {
    key: string;
    label: string;
    color: string | null;
    bare: boolean;
}

interface StageMatrixStage {
    key: string;
    label: string;
    color: string | null;
    order: number;
    /** Leaf columns shown when expanded; empty for a stage with no sub-status activity. */
    leaves: StageMatrixLeaf[];
}

interface StageMatrix {
    stages: StageMatrixStage[];
    /** Per row id: stage key → rolled-up counts (the only place stage totals are summed). */
    byRow: Map<string, Map<string, StatusRollupRow<[string, number]>>>;
}

/**
 * Rolls each row's leaf counts up into stages and works out which stage / sub-status columns
 * carry any count. A stage column = Σ its leaves; expanded, the leaves replace it, so a lead is
 * never shown in both a stage total and a sub-status column.
 */
function buildStageMatrix(
    rows: Array<{ id: string; counts: Record<string, number> }>,
    catalog: LeadStatus[],
    reportStatuses: DispositionStatusMeta[]
): StageMatrix {
    const reportMeta = new Map(reportStatuses.map((s) => [s.status_key, s]));
    const catalogByKey = new Map(catalog.map((c) => [c.status_key, c]));
    const byRow = new Map<string, Map<string, StatusRollupRow<[string, number]>>>();
    const stages = new Map<
        string,
        { meta: Omit<StageMatrixStage, 'leaves'>; children: Map<string, StageMatrixLeaf>; direct: boolean }
    >();

    for (const row of rows) {
        const rolled = rollUpByStage(
            Object.entries(row.counts ?? {}),
            catalog,
            ([key]) => key,
            ([, n]) => Number(n) || 0
        );
        byRow.set(row.id, new Map(rolled.map((r) => [r.key, r])));
        for (const r of rolled) {
            if (r.total <= 0) continue;
            let agg = stages.get(r.key);
            if (!agg) {
                const meta = reportMeta.get(r.key);
                agg = {
                    meta: {
                        key: r.key,
                        // Keys outside the catalog keep the report's own label.
                        label: catalogByKey.has(r.key) ? r.label : meta?.label || r.key,
                        color: r.color ?? meta?.color ?? null,
                        order: r.order,
                    },
                    children: new Map(),
                    direct: false,
                };
                stages.set(r.key, agg);
            }
            if (r.direct > 0) agg.direct = true;
            for (const c of r.children) {
                if (c.count > 0 && !agg.children.has(c.key)) {
                    agg.children.set(c.key, {
                        key: c.key,
                        label: c.label,
                        color: c.color ?? null,
                        bare: false,
                    });
                }
            }
        }
    }

    const orderOf = (key: string) => catalogByKey.get(key)?.display_order ?? 0;
    return {
        byRow,
        stages: [...stages.values()]
            .sort((a, b) => a.meta.order - b.meta.order || a.meta.label.localeCompare(b.meta.label))
            .map(({ meta, children, direct }) => {
                const subs = [...children.values()].sort((a, b) => orderOf(a.key) - orderOf(b.key));
                const leaves =
                    subs.length === 0
                        ? []
                        : [
                              ...(direct
                                  ? [{ key: meta.key, label: '', color: meta.color, bare: true }]
                                  : []),
                              ...subs,
                          ];
                return { ...meta, leaves };
            }),
    };
}

function StageMatrixHead({
    stages,
    expanded,
    firstLabel,
    bareLabel,
    trailing,
}: {
    stages: StageMatrixStage[];
    expanded: boolean;
    firstLabel: string;
    bareLabel: string;
    trailing: Array<{ key: string; label: string; className: string }>;
}) {
    const twoRows = expanded && stages.some((s) => s.leaves.length > 0);
    const span = twoRows ? 2 : undefined;
    const rowClass =
        'text-start text-xs font-semibold uppercase tracking-wide text-neutral-600 whitespace-nowrap';
    return (
        <thead>
            <tr className={cn(rowClass, !twoRows && 'border-b border-neutral-200')}>
                <th
                    rowSpan={span}
                    className="sticky start-0 z-10 border-b border-neutral-200 bg-white py-2 pe-3 text-start"
                >
                    {firstLabel}
                </th>
                {stages.map((s) =>
                    expanded && s.leaves.length > 0 ? (
                        <th
                            key={s.key}
                            colSpan={s.leaves.length}
                            className="whitespace-nowrap border-b border-neutral-100 pb-1 ps-5 pt-2.5 text-center font-semibold normal-case text-neutral-700"
                        >
                            <span className="inline-flex items-center gap-1.5">
                                {/* Catalog colour from API — isolated dynamic style. */}
                                <span
                                    className={cn('size-2.5 shrink-0 rounded-sm', !s.color && 'bg-primary-500')}
                                    style={s.color ? { backgroundColor: s.color } : undefined}
                                />
                                {s.label}
                            </span>
                        </th>
                    ) : (
                        <StatusHeaderCell
                            key={s.key}
                            status={{ status_key: s.key, label: s.label, color: s.color }}
                            rowSpan={span}
                            className="border-b border-neutral-200"
                        />
                    )
                )}
                {trailing.map((c) => (
                    <th
                        key={c.key}
                        rowSpan={span}
                        className={cn('whitespace-nowrap border-b border-neutral-200 py-2.5', c.className)}
                    >
                        {c.label}
                    </th>
                ))}
            </tr>
            {twoRows && (
                <tr className={cn(rowClass, 'border-b border-neutral-200')}>
                    {stages.flatMap((s) =>
                        s.leaves.map((leaf) => (
                            <th
                                key={`${s.key}:${leaf.key}:${leaf.bare}`}
                                className="whitespace-nowrap py-1.5 ps-5 text-end font-medium normal-case text-neutral-500"
                            >
                                {leaf.bare ? (
                                    <span className="italic text-neutral-400">{bareLabel}</span>
                                ) : (
                                    <span className="inline-flex items-center justify-end gap-1.5">
                                        {/* Catalog colour from API — isolated dynamic style. */}
                                        <span
                                            className={cn(
                                                'size-2 shrink-0 rounded-sm',
                                                !leaf.color && 'bg-primary-300'
                                            )}
                                            style={leaf.color ? { backgroundColor: leaf.color } : undefined}
                                        />
                                        <span className="text-neutral-600">{leaf.label}</span>
                                    </span>
                                )}
                            </th>
                        ))
                    )}
                </tr>
            )}
        </thead>
    );
}

function StageMatrixCells({
    stages,
    expanded,
    rollup,
    counts,
}: {
    stages: StageMatrixStage[];
    expanded: boolean;
    rollup: Map<string, StatusRollupRow<[string, number]>> | undefined;
    counts: Record<string, number>;
}) {
    return (
        <>
            {stages.flatMap((s) => {
                const stageRow = rollup?.get(s.key);
                if (expanded && s.leaves.length > 0) {
                    return s.leaves.map((leaf) => (
                        <CountCell
                            key={`${s.key}:${leaf.key}:${leaf.bare}`}
                            value={leaf.bare ? stageRow?.direct ?? 0 : counts?.[leaf.key] ?? 0}
                        />
                    ));
                }
                return [<CountCell key={s.key} value={stageRow?.total ?? 0} />];
            })}
        </>
    );
}

// ── Helpers ────────────────────────────────────────────────────────────

/** Resolved actor name, falling back to the raw user id when hydration fails. */
function actorName(
    row: DispositionActorRow | DispositionCallOutcomeRow | DispositionCurrentStatusRow
): string {
    return row.name ?? row.user_id;
}

/** Sum of all outcome counts for an actor row. */
function outcomeTotal(row: DispositionCallOutcomeRow): number {
    return Object.values(row.outcomes).reduce((sum, n) => sum + n, 0);
}

/**
 * Humanize a CALL_STATUS enum key for display — these are raw enum NAMES from
 * the timeline (e.g. CONNECTED, NO_ANSWER), so render them title-cased.
 */
function outcomeLabel(key: string): string {
    return key
        .toLowerCase()
        .split('_')
        .map((w) => (w ? w.charAt(0).toUpperCase() + w.slice(1) : w))
        .join(' ');
}
