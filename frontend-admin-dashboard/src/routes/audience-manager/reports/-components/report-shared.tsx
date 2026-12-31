/**
 * Shared building blocks for the Reports Center tabs — formatters, breakdown bars,
 * sortable table headers, and the canonical loading / empty /
 * error states every tab renders.
 *
 * Everything here is purely presentational; data fetching stays in the tabs.
 */
import { useState, type ReactNode } from 'react';
import { format, parseISO } from 'date-fns';
import { useTranslation } from 'react-i18next';
import { CaretDown, CaretUp, DownloadSimple } from '@phosphor-icons/react';
import { BarRow } from '@/components/design-system/bar-row';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import type { MeterTone } from '@/components/design-system/meter';
import { SectionCard } from '@/components/design-system/section-card';
import { Button } from '@/components/ui/button';
import {
    Dialog,
    DialogContent,
    DialogFooter,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { Checkbox } from '@/components/ui/checkbox';
import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';
import { isReportEndpointMissing } from '../-services/get-crm-reports';
import { type CsvCell, exportCsv } from '../-utils/export-csv';
import { useDataPrivacy } from '@/lib/privacy/data-privacy';
import { TableHead } from '@/components/ui/table';
import { formatDate, formatDateTime } from '@/lib/formatters';

// ── Tab props contract ─────────────────────────────────────────────────

/** Every Reports Center tab receives the shell's applied filter set. */
export interface ReportTabProps {
    instituteId: string;
    /** yyyy-MM-dd (inclusive). */
    fromDate: string;
    /** yyyy-MM-dd (inclusive). */
    toDate: string;
    teamId?: string;
    counsellorUserId?: string;
    /** Campaign (audience) id to scope the report to a single campaign. Only the
     *  "clean" lead-based tabs (whose queries join audience_response) honour it;
     *  the shared bar hides the picker on tabs where it can't filter cleanly. */
    audienceId?: string;
    /** Centre (sub-org) ids picked in the shared bar; NONE = no centre. Only the reports that
     *  can tell a lead's centre honour it. */
    subOrgIds?: string[];
    /** Drill to one counsellor: sets the shared counsellor filter (undefined clears it)
     *  and, when `tab` is given, opens that report. Same filter the bar's picker sets. */
    onCounsellorFilter?: (userId: string | undefined, name?: string, tab?: string) => void;
}

// ── Formatters ─────────────────────────────────────────────────────────

export function fmtMinutes(mins: number | null | undefined): string {
    if (mins == null || Number.isNaN(mins)) return '—';
    const totalMins = Math.max(0, Math.round(mins));
    const days = Math.floor(totalMins / 1440);
    const hours = Math.floor((totalMins % 1440) / 60);
    const m = totalMins % 60;
    if (days > 0) return `${days}d ${hours}h`;
    if (hours > 0) return `${hours}h ${m}m`;
    return `${m}m`;
}

export function fmtPct(p: number | null | undefined): string {
    if (p == null || Number.isNaN(p)) return '—';
    return `${p.toFixed(1)}%`;
}

export function fmtNumber(n: number | null | undefined): string {
    if (n == null) return '—';
    return n.toLocaleString();
}

/**
 * Money formatter for the revenue reports. Uses Intl currency formatting when a
 * valid ISO code is supplied; falls back to a plain grouped number otherwise.
 * Em-dash for null/NaN. Fractional digits collapse to 0 for whole amounts.
 */
export function fmtCurrency(n: number | null | undefined, currency?: string | null): string {
    if (n == null || Number.isNaN(n)) return '—';
    const fractionDigits = Number.isInteger(n) ? 0 : 2;
    try {
        if (currency) {
            return new Intl.NumberFormat(undefined, {
                style: 'currency',
                currency,
                maximumFractionDigits: fractionDigits,
                minimumFractionDigits: 0,
            }).format(n);
        }
    } catch {
        // Invalid currency code — fall through to plain number.
    }
    return n.toLocaleString(undefined, { maximumFractionDigits: fractionDigits });
}

/** Compact money for tight spots ("₹1.2L"-style via Intl compact notation). */
export function fmtCurrencyCompact(n: number | null | undefined, currency?: string | null): string {
    if (n == null || Number.isNaN(n)) return '—';
    try {
        return new Intl.NumberFormat(undefined, {
            style: currency ? 'currency' : 'decimal',
            currency: currency ?? undefined,
            notation: 'compact',
            maximumFractionDigits: 1,
        }).format(n);
    } catch {
        return n.toLocaleString();
    }
}

// ── Dates ──────────────────────────────────────────────────────────────
// On screen a date reads as it does everywhere else ("4 Oct 2026"). Files keep dd/mm/yyyy,
// which a spreadsheet can sort. Inputs are the API's ISO strings: a plain day
// ("2026-10-04"), an institute-local time ("2026-10-04T14:30") or a full timestamp
// ("2026-10-04T09:00:00Z"). parseISO reads the first two as local time, so a plain day
// never shifts by a timezone.

function parseReportDate(value: string | null | undefined): Date | null {
    if (!value) return null;
    const d = parseISO(value);
    return Number.isNaN(d.getTime()) ? null : d;
}

/** A value that carries no time of day: "2026-10-04", or exactly midnight. */
const isDateOnly = (value: string, d: Date) =>
    value.length <= 10 || (d.getHours() === 0 && d.getMinutes() === 0);

/** "4 Oct 2026"; em-dash when missing. */
export function fmtDay(value: string | null | undefined): string {
    const d = parseReportDate(value);
    return d ? formatDate(d) : '—';
}

/** "4 Oct": chart axis ticks, where the year is already in the filter bar. */
export function fmtDayShort(value: string | null | undefined): string {
    const d = parseReportDate(value);
    return d ? formatDate(d, { year: undefined }) : '';
}

/** "2:30 pm": the time half of a timestamp, for two-line date cells. */
export function fmtTime(value: string | null | undefined): string {
    const d = parseReportDate(value);
    return d ? formatDateTime(d, { day: undefined, month: undefined, year: undefined }) : '';
}

/** "4 Oct 2026, 2:30 pm"; the date alone when there is no time of day. */
export function fmtDateTime(value: string | null | undefined): string {
    const d = parseReportDate(value);
    if (!d) return '—';
    return isDateOnly(value!, d) ? formatDate(d) : formatDateTime(d);
}

/** "04/10/2026" for a file; empty when missing. */
export function csvDay(value: string | null | undefined): string {
    const d = parseReportDate(value);
    return d ? format(d, 'dd/MM/yyyy') : '';
}

/** "04/10/2026, 02:30 PM" for a file; the date alone when there is no time of day. */
export function csvDateTime(value: string | null | undefined): string {
    const d = parseReportDate(value);
    if (!d) return '';
    return format(d, isDateOnly(value!, d) ? 'dd/MM/yyyy' : 'dd/MM/yyyy, hh:mm a');
}

/** Days with one decimal ("3.5d"); em-dash when unknown. */
export function fmtDays(d: number | null | undefined): string {
    if (d == null || Number.isNaN(d)) return '—';
    return `${d.toFixed(1)}d`;
}

/** A conversion rate of 15% or more is good news; anything else is just a number. */
export function convRateClass(rate: number | null | undefined): string {
    if (rate == null) return 'text-neutral-500';
    return rate >= 15 ? 'font-medium text-success-700' : '';
}

/** The answering time the institute promised: met four times in five, or missed more than half. */
export function tatMetClass(rate: number | null | undefined): string {
    if (rate == null) return 'text-neutral-500';
    if (rate >= 80) return 'font-medium text-success-700';
    return rate < 50 ? 'font-medium text-danger-600' : '';
}

/** The usual three temperatures, for a tier the institute gave no colour. */
export function tierTone(tier: string): MeterTone {
    switch (tier) {
        case 'HOT':
            return 'danger';
        case 'WARM':
            return 'warning';
        case 'COLD':
            return 'info';
        default:
            return 'neutral';
    }
}

// ── Section / breakdown shells ─────────────────────────────────────────

export function ReportSection({
    title,
    actions,
    children,
    className,
}: {
    title: string;
    /** Right-aligned header slot (e.g. CSV export button, sub-stats). */
    actions?: ReactNode;
    children: ReactNode;
    className?: string;
}) {
    return (
        <SectionCard
            title={title}
            actions={actions}
            className={className}
            bodyClassName="flex flex-col gap-4"
        >
            {children}
        </SectionCard>
    );
}

export function BreakdownCard({ title, children }: { title: string; children: ReactNode }) {
    return (
        <SectionCard title={title} bodyClassName="flex flex-col gap-1">
            {children}
        </SectionCard>
    );
}

export interface BreakdownBarProps {
    label: string;
    count: number;
    total: number;
    converted?: number;
    /** The colour the institute gave this tier or status. */
    colorHex?: string;
    tone?: MeterTone;
    /** Drill-through — when set the row becomes clickable. */
    onClick?: () => void;
}
/** One row of a breakdown; the dark part of the bar is what converted. */
export function BreakdownBar({
    label,
    count,
    total,
    converted,
    colorHex,
    tone,
    onClick,
}: BreakdownBarProps) {
    const { t } = useTranslation('audienceManagerReportShared');
    return (
        <BarRow
            stacked
            label={label}
            value={count}
            max={total}
            part={converted}
            hint={converted != null ? t('breakdownBar.converted', { count: converted }) : undefined}
            color={colorHex}
            tone={tone}
            onClick={onClick}
        />
    );
}

// ── Loading / empty / error states ─────────────────────────────────────

export function EmptyHint({ message }: { message?: string }) {
    const { t } = useTranslation('audienceManagerReportShared');
    return <EmptyState compact title={message ?? t('emptyHint.default')} />;
}

/** Skeleton for a whole tab — the numbers, then a table block. */
export function ReportTabSkeleton() {
    const { t } = useTranslation('audienceManagerReportShared');
    return (
        <div className="flex flex-col gap-5" aria-busy="true" aria-label={t('skeleton.ariaLabel')}>
            <Skeleton className="h-24 rounded-xl" />
            <Skeleton className="h-72 rounded-xl" />
        </div>
    );
}

/**
 * Graceful tab-level error. Distinguishes "endpoint not deployed yet"
 * (404 / gateway 403 — the immediate post-merge reality) from a generic
 * failure, and offers a retry for the latter.
 */
export function ReportErrorState({ error, onRetry }: { error: unknown; onRetry?: () => void }) {
    const { t } = useTranslation('audienceManagerReportShared');
    if (isReportEndpointMissing(error)) {
        return (
            <EmptyState
                title={t('errorState.deployPendingTitle')}
                description={t('errorState.deployPendingBody')}
            />
        );
    }
    return (
        <ErrorState
            title={t('errorState.genericTitle')}
            message={t('errorState.genericBody')}
            onRetry={onRetry}
        />
    );
}

// ── CSV export button ──────────────────────────────────────────────────

export function ExportCsvButton({
    onClick,
    disabled,
    label,
}: {
    onClick: () => void;
    disabled?: boolean;
    label?: string;
}) {
    const { t } = useTranslation('audienceManagerReportShared');
    const { blockExport } = useDataPrivacy();
    if (blockExport) return null;
    return (
        <Button
            size="sm"
            variant="outline"
            className="gap-1.5"
            onClick={onClick}
            disabled={disabled}
        >
            <DownloadSimple size={14} />
            {label ?? t('export.defaultLabel')}
        </Button>
    );
}

/**
 * Drop-in upgrade for ExportCsvButton that shows a column-selection dialog
 * before downloading. `getHeadersAndRows` is called lazily when the user
 * opens the picker so no computation happens until they click Export.
 */
export function ExportWithColumnPickerButton({
    filename,
    getHeadersAndRows,
    disabled,
    label,
}: {
    filename: string;
    getHeadersAndRows: () => { headers: string[]; rows: CsvCell[][] };
    disabled?: boolean;
    label?: string;
}) {
    const { t } = useTranslation('audienceManagerReportShared');
    const { blockExport } = useDataPrivacy();
    const [open, setOpen] = useState(false);
    const [headers, setHeaders] = useState<string[]>([]);
    const [rows, setRows] = useState<CsvCell[][]>([]);
    const [selected, setSelected] = useState<Set<string>>(new Set());

    const handleOpen = () => {
        const { headers: h, rows: r } = getHeadersAndRows();
        setHeaders(h);
        setRows(r);
        setSelected(new Set(h));
        setOpen(true);
    };

    const handleExport = () => {
        const indices = headers.map((_, i) => i).filter((i) => selected.has(headers[i]!));
        exportCsv(
            filename,
            indices.map((i) => headers[i]!),
            rows.map((row) => indices.map((i) => row[i]))
        );
        setOpen(false);
    };

    const toggleCol = (h: string, checked: boolean) =>
        setSelected((prev) => {
            const next = new Set(prev);
            if (checked) next.add(h);
            else next.delete(h);
            return next;
        });

    if (blockExport) return null;

    return (
        <>
            <Button
                size="sm"
                variant="outline"
                className="gap-1.5"
                onClick={handleOpen}
                disabled={disabled}
            >
                <DownloadSimple size={14} />
                {label ?? t('export.defaultLabel')}
            </Button>
            <Dialog open={open} onOpenChange={setOpen}>
                <DialogContent className="sm:max-w-sm">
                    <DialogHeader>
                        <DialogTitle>{t('export.dialogTitle')}</DialogTitle>
                    </DialogHeader>
                    <div className="flex flex-col gap-3 py-1">
                        <div className="flex items-center gap-1.5 text-caption">
                            <button
                                type="button"
                                onClick={() => setSelected(new Set(headers))}
                                className="text-primary-600 hover:underline"
                            >
                                {t('export.selectAll')}
                            </button>
                            <span className="text-neutral-300">·</span>
                            <button
                                type="button"
                                onClick={() => setSelected(new Set())}
                                className="text-primary-600 hover:underline"
                            >
                                {t('export.deselectAll')}
                            </button>
                        </div>
                        <div className="flex max-h-64 flex-col gap-0.5 overflow-y-auto rounded-md border border-neutral-200 p-2">
                            {headers.map((h) => (
                                <label
                                    key={h}
                                    className="flex cursor-pointer items-center gap-2 rounded px-2 py-1.5 text-sm hover:bg-neutral-100"
                                >
                                    <Checkbox
                                        checked={selected.has(h)}
                                        onCheckedChange={(chk) => toggleCol(h, chk === true)}
                                    />
                                    {h}
                                </label>
                            ))}
                        </div>
                    </div>
                    <DialogFooter className="items-center sm:justify-between">
                        <span className="text-caption text-neutral-500">
                            {t('export.columnsSelected', {
                                selected: selected.size,
                                total: headers.length,
                            })}
                        </span>
                        <div className="flex gap-2">
                            <Button variant="outline" size="sm" onClick={() => setOpen(false)}>
                                {t('export.cancel')}
                            </Button>
                            <Button size="sm" onClick={handleExport} disabled={selected.size === 0}>
                                <DownloadSimple size={14} />
                                {t('export.export')}
                            </Button>
                        </div>
                    </DialogFooter>
                </DialogContent>
            </Dialog>
        </>
    );
}

// ── Sortable heading ───────────────────────────────────────────────────

export interface SortableHeaderProps<K extends string> {
    label: string;
    sortKey: K;
    current: K;
    dir: 'asc' | 'desc';
    onClick: (k: K) => void;
    align?: 'left' | 'right';
}

/** A column heading that sorts. The arrow sits on the inner side, so a number column's
 *  heading stays flush with its numbers. */
export function SortableHeader<K extends string>({
    label,
    sortKey,
    current,
    dir,
    onClick,
    align = 'right',
}: SortableHeaderProps<K>) {
    const active = current === sortKey;
    return (
        <TableHead
            className={cn(align === 'right' && 'text-end')}
            aria-sort={active ? (dir === 'asc' ? 'ascending' : 'descending') : undefined}
        >
            <button
                type="button"
                onClick={() => onClick(sortKey)}
                className={cn(
                    'inline-flex items-center gap-1 rounded-sm font-medium transition-colors hover:text-neutral-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
                    align === 'right' && 'flex-row-reverse',
                    active && 'text-neutral-900'
                )}
            >
                {label}
                {active && (dir === 'asc' ? <CaretUp size={10} /> : <CaretDown size={10} />)}
            </button>
        </TableHead>
    );
}

/**
 * Recent Leads filters for one source row. A row named after a campaign type (see the backend's
 * ReportSourceSql) filters on that type; any other row filters on its source.
 */
export function sourceDrillSearch(row: {
    source_type: string | null;
    campaign_type?: string | null;
}): { source?: string; campaignType?: string } {
    if (row.campaign_type) return { campaignType: row.campaign_type };
    return { source: row.source_type ?? undefined };
}
