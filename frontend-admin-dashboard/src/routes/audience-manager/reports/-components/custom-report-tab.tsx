/**
 * Reports Center — Custom Report Builder tab.
 *
 * Self-serve report builder over a curated semantic model. The user picks dimensions (group-by),
 * measures (aggregates) and filters from the server's catalog (GET /custom/catalog), then runs the
 * spec (POST /custom/run). No SQL ever leaves the browser — only whitelisted field keys. The page
 * date range + team/counsellor scope from the shared filter bar are applied to every run.
 *
 * Matrix view: when the result has exactly two dimensions and one measure (e.g. Counsellor ×
 * Current status → Leads), a client-side pivot renders the second dimension as columns — the
 * same grid shape as the Dispositions-tab matrices. Pure presentation; the flat rows from the
 * server are the source of truth and the CSV export follows whichever view is active.
 */
import { useMemo, useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { ArrowClockwise, Play } from '@phosphor-icons/react';
import { Button } from '@/components/ui/button';
import { cn } from '@/lib/utils';
import {
    customCatalogQueryKey,
    fetchCustomCatalog,
    runCustomReport,
    type CustomReportFilter,
} from '../-services/get-custom-report';
import {
    EmptyHint,
    ExportWithColumnPickerButton,
    ReportErrorState,
    ReportSection,
    ReportTabSkeleton,
    type ReportTabProps,
} from './report-shared';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import { codeToWords } from '@/lib/formatters';

export function CustomReportTab({
    instituteId,
    fromDate,
    toDate,
    teamId,
    counsellorUserId,
}: ReportTabProps) {
    const { t } = useTranslation('audienceManagerCustomReportTab');

    const catalog = useQuery({
        queryKey: customCatalogQueryKey(instituteId),
        queryFn: () => fetchCustomCatalog(instituteId),
        enabled: !!instituteId,
        staleTime: 5 * 60 * 1000,
        retry: false,
    });

    const [dims, setDims] = useState<string[]>([]);
    const [measures, setMeasures] = useState<string[]>([]);
    const [filters, setFilters] = useState<Record<string, string[]>>({});
    const [matrixView, setMatrixView] = useState(false);

    const run = useMutation({ mutationFn: runCustomReport });

    const canRun = dims.length > 0 && measures.length > 0 && !!instituteId;

    const toggle = (list: string[], set: (v: string[]) => void, key: string) =>
        set(list.includes(key) ? list.filter((k) => k !== key) : [...list, key]);

    const toggleFilterValue = (field: string, value: string) =>
        setFilters((prev) => {
            const cur = prev[field] ?? [];
            const next = cur.includes(value) ? cur.filter((v) => v !== value) : [...cur, value];
            return { ...prev, [field]: next };
        });

    const doRun = () => {
        if (!canRun) return;
        const activeFilters: CustomReportFilter[] = Object.entries(filters)
            .filter(([, values]) => values.length > 0)
            .map(([field, values]) => ({ field, values }));
        run.mutate({
            instituteId,
            fromDate,
            toDate,
            teamId,
            counsellorUserId,
            dimensions: dims,
            measures,
            filters: activeFilters,
        });
    };

    const result = run.data ?? null;

    // Pivot the flat rows into a first-dim × second-dim grid — only defined for
    // exactly 2 dimensions + 1 measure (any other spec keeps the flat table).
    const pivot = useMemo(() => {
        if (!result) return null;
        const dimCols = result.columns.filter((c) => c.kind === 'dimension');
        const measCols = result.columns.filter((c) => c.kind === 'measure');
        if (dimCols.length !== 2 || measCols.length !== 1) return null;
        const colKeys: string[] = [];
        const rowOrder: string[] = [];
        const cells = new Map<string, Record<string, number | null>>();
        for (const row of result.rows) {
            const r = row[0] == null ? '—' : String(row[0]);
            const c = row[1] == null ? '—' : String(row[1]);
            const v = typeof row[2] === 'number' ? row[2] : null;
            if (!colKeys.includes(c)) colKeys.push(c);
            if (!cells.has(r)) {
                rowOrder.push(r);
                cells.set(r, {});
            }
            cells.get(r)![c] = v;
        }
        colKeys.sort((a, b) => a.localeCompare(b));
        return {
            rowDim: dimCols[0]!,
            colDim: dimCols[1]!,
            measure: measCols[0]!,
            colKeys,
            rows: rowOrder.map((r) => ({ key: r, values: cells.get(r)! })),
        };
    }, [result]);

    const showMatrix = matrixView && !!pivot;

    if (catalog.isLoading) return <ReportTabSkeleton />;
    if (catalog.isError)
        return <ReportErrorState error={catalog.error} onRetry={() => catalog.refetch()} />;

    const data = catalog.data;

    return (
        <div className="flex flex-col gap-6">
            <ReportSection title={t('buildSection.title')}>
                <FieldPicker
                    label={t('buildSection.groupByLabel')}
                    fields={data?.dimensions ?? []}
                    selected={dims}
                    onToggle={(k) => toggle(dims, setDims, k)}
                />
                <FieldPicker
                    label={t('buildSection.measuresLabel')}
                    fields={data?.measures ?? []}
                    selected={measures}
                    onToggle={(k) => toggle(measures, setMeasures, k)}
                />

                {(data?.filters ?? []).some((f) => f.options.length > 0) && (
                    <div className="flex flex-col gap-3 border-t border-neutral-100 pt-4">
                        <h3 className="text-body font-medium text-neutral-900">
                            {t('buildSection.filtersHeading')}
                        </h3>
                        {(data?.filters ?? [])
                            .filter((f) => f.options.length > 0)
                            .map((f) => (
                                <div key={f.key} className="flex flex-col gap-1.5">
                                    <span className="text-caption text-neutral-600">{f.label}</span>
                                    <div className="flex flex-wrap gap-1.5">
                                        {f.options.map((o) => {
                                            const active = (filters[f.key] ?? []).includes(o.value);
                                            return (
                                                <Chip
                                                    key={o.value}
                                                    label={onScreen(f.key, o.label)}
                                                    active={active}
                                                    onClick={() =>
                                                        toggleFilterValue(f.key, o.value)
                                                    }
                                                />
                                            );
                                        })}
                                    </div>
                                </div>
                            ))}
                    </div>
                )}

                <div className="flex items-center gap-3 border-t border-neutral-100 pt-4">
                    <Button
                        onClick={doRun}
                        disabled={!canRun || run.isPending}
                        size="sm"
                        className="gap-1.5"
                    >
                        {run.isPending ? (
                            <ArrowClockwise size={14} className="animate-spin" />
                        ) : (
                            <Play size={14} />
                        )}
                        {t('buildSection.runButton')}
                    </Button>
                    {!canRun && (
                        <span className="text-caption text-neutral-500">
                            {t('buildSection.pickHint')}
                        </span>
                    )}
                </div>
            </ReportSection>

            {run.isError && <ReportErrorState error={run.error} onRetry={doRun} />}

            {result && (
                <ReportSection
                    title={t('resultSection.title')}
                    actions={
                        <div className="flex items-center gap-2">
                            {pivot && (
                                <Chip
                                    label={t('resultSection.matrixViewLabel')}
                                    active={matrixView}
                                    onClick={() => setMatrixView((v) => !v)}
                                />
                            )}
                            <ExportWithColumnPickerButton
                                filename={`custom-report_${fromDate}_${toDate}.csv`}
                                disabled={result.rows.length === 0}
                                getHeadersAndRows={() =>
                                    showMatrix && pivot
                                        ? {
                                              headers: [
                                                  pivot.rowDim.label,
                                                  ...pivot.colKeys,
                                                  t('resultSection.totalColumn'),
                                              ],
                                              rows: pivot.rows.map((r) => [
                                                  r.key,
                                                  ...pivot.colKeys.map((k) =>
                                                      formatCell(r.values[k] ?? null, 'number')
                                                  ),
                                                  formatCell(pivotRowTotal(r.values), 'number'),
                                              ]),
                                          }
                                        : {
                                              headers: result.columns.map((c) => c.label),
                                              rows: result.rows.map((row) =>
                                                  row.map((cell, i) =>
                                                      formatCell(cell, result.columns[i]?.type)
                                                  )
                                              ),
                                          }
                                }
                            />
                        </div>
                    }
                >
                    {result.rows.length === 0 ? (
                        <EmptyHint message={t('resultSection.emptyHint')} />
                    ) : showMatrix && pivot ? (
                        <>
                            <Table flush>
                                <TableHeader>
                                    <TableRow className="whitespace-nowrap">
                                        <TableHead className="sticky start-0 z-10 bg-white">
                                            {pivot.rowDim.label}
                                        </TableHead>
                                        {pivot.colKeys.map((k) => (
                                            <TableHead key={k} className="text-end">
                                                {onScreen(pivot.colDim.key, k)}
                                            </TableHead>
                                        ))}
                                        <TableHead className="text-end">
                                            {t('resultSection.totalColumn')}
                                        </TableHead>
                                    </TableRow>
                                </TableHeader>
                                <TableBody>
                                    {pivot.rows.map((r) => (
                                        <TableRow key={r.key}>
                                            <TableCell className="sticky start-0 z-10 min-w-48 bg-white font-medium text-neutral-900 group-hover/row:bg-neutral-50">
                                                {onScreen(pivot.rowDim.key, r.key)}
                                            </TableCell>
                                            {pivot.colKeys.map((k) => {
                                                const v = r.values[k];
                                                return (
                                                    <TableCell
                                                        key={k}
                                                        className={cn(
                                                            'text-end',
                                                            v != null && v !== 0
                                                                ? 'text-neutral-800'
                                                                : 'text-neutral-500'
                                                        )}
                                                    >
                                                        {formatCell(v ?? 0, 'number')}
                                                    </TableCell>
                                                );
                                            })}
                                            <TableCell className="text-end font-semibold text-neutral-900">
                                                {formatCell(pivotRowTotal(r.values), 'number')}
                                            </TableCell>
                                        </TableRow>
                                    ))}
                                </TableBody>
                            </Table>
                            <p className="text-caption text-neutral-500">
                                {t('resultSection.matrixCaption', {
                                    measure: pivot.measure.label,
                                    rowDim: pivot.rowDim.label.toLowerCase(),
                                    colDim: pivot.colDim.label.toLowerCase(),
                                })}
                            </p>
                            {result.truncated && (
                                <p className="text-caption text-warning-700">
                                    {t('resultSection.truncatedMatrix', {
                                        count: result.row_count,
                                    })}
                                </p>
                            )}
                        </>
                    ) : (
                        <>
                            <Table flush>
                                <TableHeader>
                                    <TableRow className="whitespace-nowrap">
                                        {result.columns.map((c) => (
                                            <TableHead
                                                key={c.key}
                                                className={cn(
                                                    c.kind === 'measure' ? 'text-end' : ''
                                                )}
                                            >
                                                {c.label}
                                            </TableHead>
                                        ))}
                                    </TableRow>
                                </TableHeader>
                                <TableBody>
                                    {result.rows.map((row, ri) => (
                                        <TableRow key={ri}>
                                            {row.map((cell, ci) => {
                                                const col = result.columns[ci];
                                                return (
                                                    <TableCell
                                                        key={ci}
                                                        className={cn(
                                                            col?.kind === 'measure'
                                                                ? 'text-end'
                                                                : 'font-medium text-neutral-900'
                                                        )}
                                                    >
                                                        {col?.kind === 'dimension' && cell != null
                                                            ? onScreen(col.key, String(cell))
                                                            : formatCell(cell, col?.type)}
                                                    </TableCell>
                                                );
                                            })}
                                        </TableRow>
                                    ))}
                                </TableBody>
                            </Table>
                            {result.truncated && (
                                <p className="text-caption text-warning-700">
                                    {t('resultSection.truncatedTable', {
                                        count: result.row_count,
                                    })}
                                </p>
                            )}
                        </>
                    )}
                </ReportSection>
            )}
        </div>
    );
}

function FieldPicker({
    label,
    fields,
    selected,
    onToggle,
}: {
    label: string;
    fields: { key: string; label: string }[];
    selected: string[];
    onToggle: (key: string) => void;
}) {
    return (
        <div className="flex flex-col gap-1.5">
            <span className="text-body font-medium text-neutral-900">{label}</span>
            <div className="flex flex-wrap gap-1.5">
                {fields.map((f) => (
                    <Chip
                        key={f.key}
                        label={f.label}
                        active={selected.includes(f.key)}
                        onClick={() => onToggle(f.key)}
                    />
                ))}
            </div>
        </div>
    );
}

function Chip({ label, active, onClick }: { label: string; active: boolean; onClick: () => void }) {
    return (
        <button
            type="button"
            onClick={onClick}
            aria-pressed={active}
            className={cn(
                'rounded-full border px-3 py-1 text-caption transition-colors',
                active
                    ? 'border-primary-300 bg-primary-50 font-medium text-primary-700'
                    : 'border-neutral-200 text-neutral-700 hover:border-neutral-300 hover:bg-neutral-50'
            )}
        >
            {label}
        </button>
    );
}

/** Fields whose values are system codes. The rest hold names, months and labels people typed. */
const CODE_FIELDS = new Set(['source_type', 'lead_tier']);

/** What the server sends where a lead has no value. */
const EMPTY_CODES = new Set(['NO_RESPONSE', 'UNKNOWN']);

/**
 * A status the institute has not named arrives as its key (CONVERTED, NOT_INTERESTED). A name
 * people typed stays as typed, capitals and all: "DNP" is not a code.
 */
const isStatusKey = (value: string) =>
    ['LEAD', 'CONVERTED', 'LOST'].includes(value) || /^[A-Z0-9]+(_[A-Z0-9]+)+$/.test(value);

/** A value in the table or on a filter. Files keep the stored value, so they match other exports. */
const onScreen = (field: string, value: string) =>
    CODE_FIELDS.has(field) ||
    EMPTY_CODES.has(value) ||
    (field === 'conversion_status' && isStatusKey(value))
        ? codeToWords(value)
        : value;

/** Sum of a pivot row's cell values (nulls skipped) for the trailing Total column. */
function pivotRowTotal(values: Record<string, number | null>): number {
    return Object.values(values).reduce<number>((sum, v) => sum + (v ?? 0), 0);
}

/** Measures render as grouped numbers; dimensions as their string value. Null → em-dash. */
function formatCell(cell: string | number | null, type?: string): string {
    if (cell == null) return '—';
    if (type === 'number' && typeof cell === 'number') {
        return cell.toLocaleString(undefined, { maximumFractionDigits: 2 });
    }
    return String(cell);
}
