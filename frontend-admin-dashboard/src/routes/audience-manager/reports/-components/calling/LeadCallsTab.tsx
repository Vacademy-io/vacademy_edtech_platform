/**
 * Reports Center — Lead Calls tab (lead-wise call report).
 *
 * Answers "how many times did we try each lead, and with what outcome?" plus
 * "which new leads never got a single call?":
 *
 *   1. KPI strip — leads called / total dials / connected / callback /
 *      tried-but-never-connected / new leads never called.
 *   2. Two switchable views over the same window:
 *      - Called leads: one row per lead with attempt + outcome counts
 *        (connected / callback / didn't pick up), last call and next promised
 *        callback. Most-tried leads first.
 *      - Never called: in-window new leads with zero dials ever, newest first.
 *
 * The outcome buckets are NOT mutually exclusive (a connected call can also log
 * a callback disposition) so they are shown side by side, never summed.
 * Server-side pagination + name/phone search. Read-only.
 */
import { hasHierarchy, useLeadStatuses } from '@/hooks/use-lead-statuses';
import { useEffect, useState } from 'react';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/utils';
import { humanizeCallStatus } from '@/hooks/use-lead-report-settings';
import {
    callsByLeadQueryKey,
    fetchCallsByLead,
    type CalledLeadRow,
    type CallsByLeadView,
    type UncalledLeadRow,
} from './calling-reports-service';
import {
    csvDateTime,
    EmptyHint,
    ExportWithColumnPickerButton,
    fmtDateTime,
    fmtDay,
    fmtNumber,
    fmtTime,
    ReportErrorState,
    ReportSection,
    type ReportTabProps,
    ReportTabSkeleton,
} from '../report-shared';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { Segmented } from '@/components/design-system/segmented';
import { MyPagination } from '@/components/design-system/pagination';
import { codeToWords } from '@/lib/formatters';
import { SearchField } from '@/components/design-system/search-field';

const PAGE_SIZE = 25;

export default function LeadCallsTab({
    instituteId,
    fromDate,
    toDate,
    teamId,
    counsellorUserId,
    audienceId,
}: ReportTabProps) {
    const { t } = useTranslation('audienceManagerLeadCallsTab');
    const { statuses: leadStatuses } = useLeadStatuses();
    const [view, setView] = useState<CallsByLeadView>('CALLED');
    const [page, setPage] = useState(0);
    const [searchInput, setSearchInput] = useState('');
    const [search, setSearch] = useState('');

    // Debounced search — also resets to the first page.
    useEffect(() => {
        const timer = setTimeout(() => {
            setSearch(searchInput.trim());
            setPage(0);
        }, 400);
        return () => clearTimeout(timer);
    }, [searchInput]);

    // New filter window/scope invalidates the page cursor.
    useEffect(() => {
        setPage(0);
    }, [instituteId, fromDate, toDate, teamId, counsellorUserId, audienceId, view]);

    const params = {
        instituteId,
        fromDate,
        toDate,
        teamId,
        counsellorUserId,
        audienceId,
        search,
        view,
        page,
        size: PAGE_SIZE,
    };

    const query = useQuery({
        queryKey: callsByLeadQueryKey(params),
        queryFn: () => fetchCallsByLead(params),
        enabled: !!instituteId,
        staleTime: 60_000,
        retry: false,
        placeholderData: keepPreviousData,
    });

    if (query.isLoading) return <ReportTabSkeleton />;
    if (query.isError) {
        return <ReportErrorState error={query.error} onRetry={() => query.refetch()} />;
    }

    const summary = query.data?.summary;
    const calledRows = query.data?.rows ?? [];
    const uncalledRows = query.data?.uncalled_rows ?? [];
    const totalRows = query.data?.total_rows ?? 0;
    const pageCount = Math.max(1, Math.ceil(totalRows / PAGE_SIZE));

    // Exports name the stage too, once the institute groups its statuses.
    const withStage = hasHierarchy(leadStatuses);
    const getCalledExportData = () => ({
        headers: [
            t('field.lead'),
            t('field.phone'),
            t('field.status'),
            ...(withStage ? [t('field.stage', { defaultValue: 'Lead stage' })] : []),
            t('field.counsellor'),
            t('field.attempts'),
            t('field.connected'),
            t('field.callback'),
            t('field.notPickedUp'),
            t('field.failed'),
            t('field.lastCall'),
            t('field.lastOutcome'),
            t('field.nextCallback'),
        ],
        rows: calledRows.map((r) => [
            r.lead_name ?? '',
            r.lead_phone ?? '',
            r.lead_status_label ?? '',
            ...(withStage ? [r.lead_stage_label ?? ''] : []),
            r.counsellor_name ?? r.counsellor_user_id ?? '',
            r.attempts,
            r.connected,
            r.callbacks,
            r.not_picked,
            r.failed,
            csvDateTime(r.last_call_at),
            // Bug fix: this used to emit the raw last_disposition_key (e.g.
            // "NOT_INTERESTED") straight from the backend when present, instead
            // of humanizing it like the on-screen table does (see
            // CalledLeadsTable below) — the export column silently disagreed
            // with what the user saw on screen.
            r.last_disposition_key
                ? codeToWords(r.last_disposition_key)
                : humanizeCallStatus(r.last_call_status ?? ''),
            csvDateTime(r.next_callback_at),
        ]),
    });

    const getUncalledExportData = () => ({
        headers: [
            t('field.lead'),
            t('field.phone'),
            t('field.source'),
            t('field.status'),
            ...(withStage ? [t('field.stage', { defaultValue: 'Lead stage' })] : []),
            t('field.assignedCounsellor'),
            t('field.submitted'),
        ],
        rows: uncalledRows.map((r) => [
            r.lead_name ?? '',
            r.lead_phone ?? '',
            codeToWords(r.source_type),
            r.lead_status_label ?? '',
            ...(withStage ? [r.lead_stage_label ?? ''] : []),
            r.counsellor_name ?? r.counsellor_user_id ?? '',
            csvDateTime(r.submitted_at),
        ]),
    });

    return (
        <div className="flex flex-col gap-6">
            {/* ── KPI strip ────────────────────────────────────────────────── */}
            <StatStrip columns={3}>
                <Stat
                    label={t('kpi.leadsCalled.label')}
                    value={fmtNumber(summary?.leads_called)}
                    hint={t('kpi.leadsCalled.sub')}
                />
                <Stat
                    label={t('kpi.totalDials.label')}
                    value={fmtNumber(summary?.total_dials)}
                    hint={t('kpi.totalDials.sub')}
                />
                <Stat
                    label={t('kpi.connected.label')}
                    value={fmtNumber(summary?.leads_connected)}
                    hint={t('kpi.connected.sub')}
                />
                <Stat
                    label={t('kpi.callbackAsked.label')}
                    value={fmtNumber(summary?.leads_callback)}
                    hint={t('kpi.callbackAsked.sub')}
                />
                <Stat
                    label={t('kpi.neverConnected.label')}
                    value={fmtNumber(summary?.leads_never_connected)}
                    hint={t('kpi.neverConnected.sub')}
                    tone="warning"
                />
                <Stat
                    label={t('kpi.newLeadsNotCalled.label')}
                    value={fmtNumber(summary?.uncalled_new_leads)}
                    hint={t('kpi.newLeadsNotCalled.sub')}
                    tone="danger"
                    onClick={() => setView('UNCALLED')}
                />
            </StatStrip>

            {/* ── Lead table ───────────────────────────────────────────────── */}
            <ReportSection
                title={view === 'CALLED' ? t('section.titleCalled') : t('section.titleUncalled')}
                actions={
                        <ExportWithColumnPickerButton
                            filename={`lead-calls-${view.toLowerCase()}_${fromDate}_${toDate}.csv`}
                            disabled={
                                view === 'CALLED'
                                    ? calledRows.length === 0
                                    : uncalledRows.length === 0
                            }
                            getHeadersAndRows={
                                view === 'CALLED' ? getCalledExportData : getUncalledExportData
                            }
                        />
                }
            >
                <div className="flex flex-wrap items-center justify-between gap-2">
                    <SearchField
                        value={searchInput}
                        onChange={(e) => setSearchInput(e.target.value)}
                        placeholder={t('search.placeholder')}
                        aria-label={t('search.ariaLabel')}
                    />
                    <Segmented
                        value={view}
                        onChange={setView}
                        options={[
                            {
                                value: 'CALLED',
                                label: t('view.called', { count: summary?.leads_called ?? 0 }),
                            },
                            {
                                value: 'UNCALLED',
                                label: t('view.uncalled', {
                                    count: summary?.uncalled_new_leads ?? 0,
                                }),
                            },
                        ]}
                    />
                </div>
                {view === 'CALLED' ? (
                    calledRows.length === 0 ? (
                        <EmptyHint message={t('empty.noCalls')} />
                    ) : (
                        <CalledLeadsTable rows={calledRows} />
                    )
                ) : uncalledRows.length === 0 ? (
                    <EmptyHint message={t('empty.allCalled')} />
                ) : (
                    <UncalledLeadsTable rows={uncalledRows} />
                )}

                {totalRows > PAGE_SIZE && (
                    <MyPagination
                        currentPage={page}
                        totalPages={pageCount}
                        onPageChange={setPage}
                        totalElements={totalRows}
                        pageSize={PAGE_SIZE}
                    />
                )}
                <p className="text-caption text-neutral-500">
                    {view === 'CALLED' ? t('footnote.called') : t('footnote.uncalled')}
                </p>
            </ReportSection>
        </div>
    );
}

// ── Called-leads table ─────────────────────────────────────────────────

function CalledLeadsTable({ rows }: { rows: CalledLeadRow[] }) {
    const { t } = useTranslation('audienceManagerLeadCallsTab');
    return (
        <Table flush>
                <TableHeader>
                    <TableRow>
                        <TableHead className="sticky start-0 z-10 bg-white">
                            {t('field.lead')}
                        </TableHead>
                        <TableHead>{t('field.status')}</TableHead>
                        <TableHead>{t('field.counsellor')}</TableHead>
                        <TableHead className="text-end">{t('field.attempts')}</TableHead>
                        <TableHead className="text-end">
                            {t('field.connected')}
                        </TableHead>
                        <TableHead className="text-end">
                            {t('field.callback')}
                        </TableHead>
                        <TableHead className="text-end">
                            {t('field.notPickedUp')}
                        </TableHead>
                        <TableHead className="text-end">{t('field.failed')}</TableHead>
                        <TableHead>{t('field.lastCall')}</TableHead>
                        <TableHead>{t('field.nextCallback')}</TableHead>
                    </TableRow>
                </TableHeader>
                <TableBody>
                    {rows.map((r) => (
                        <TableRow
                            key={r.response_id}
                        >
                            <TableCell className="sticky start-0 z-10 min-w-44 bg-white group-hover/row:bg-neutral-50">
                                <div className="flex flex-col">
                                    <span className="font-medium text-neutral-900">
                                        {r.lead_name || t('row.unknownLead')}
                                    </span>
                                    {r.lead_phone && (
                                        <span className="text-caption text-neutral-500">
                                            {r.lead_phone}
                                        </span>
                                    )}
                                </div>
                            </TableCell>
                            <TableCell>
                                <LeadStatusChip
                                    label={r.lead_status_label}
                                    color={r.lead_status_color}
                                />
                            </TableCell>
                            <TableCell className="whitespace-nowrap">
                                {r.counsellor_name ?? r.counsellor_user_id ?? '—'}
                            </TableCell>
                            <TableCell className="text-end font-semibold text-neutral-900">
                                {fmtNumber(r.attempts)}
                            </TableCell>
                            <OutcomeCell value={r.connected} />
                            <OutcomeCell value={r.callbacks} />
                            <OutcomeCell value={r.not_picked} />
                            <OutcomeCell value={r.failed} />
                            <TableCell>
                                <div className="flex flex-col">
                                    <span className="whitespace-nowrap">{fmtDay(r.last_call_at)}</span>
                                    <span className="text-caption text-neutral-500">
                                        {[
                                            fmtTime(r.last_call_at),
                                            r.last_disposition_key
                                                ? codeToWords(r.last_disposition_key)
                                                : humanizeCallStatus(r.last_call_status ?? ''),
                                        ]
                                            .filter(Boolean)
                                            .join(' · ')}
                                    </span>
                                </div>
                            </TableCell>
                            <TableCell
                                className={cn(
                                    'whitespace-nowrap',
                                    !r.next_callback_at && 'text-neutral-500'
                                )}
                            >
                                {r.next_callback_at ? (
                                    <div className="flex flex-col">
                                        <span>{fmtDay(r.next_callback_at)}</span>
                                        <span className="text-caption">{fmtTime(r.next_callback_at)}</span>
                                    </div>
                                ) : (
                                    '—'
                                )}
                            </TableCell>
                        </TableRow>
                    ))}
                </TableBody>
            </Table>
    );
}

// ── Uncalled-leads table ───────────────────────────────────────────────

function UncalledLeadsTable({ rows }: { rows: UncalledLeadRow[] }) {
    const { t } = useTranslation('audienceManagerLeadCallsTab');
    return (
        <Table flush>
                <TableHeader>
                    <TableRow className="whitespace-nowrap">
                        <TableHead className="sticky start-0 z-10 bg-white">
                            {t('field.lead')}
                        </TableHead>
                        <TableHead>{t('field.source')}</TableHead>
                        <TableHead>{t('field.status')}</TableHead>
                        <TableHead>{t('field.assignedCounsellor')}</TableHead>
                        <TableHead>{t('field.submitted')}</TableHead>
                    </TableRow>
                </TableHeader>
                <TableBody>
                    {rows.map((r) => (
                        <TableRow
                            key={r.response_id}
                        >
                            <TableCell className="sticky start-0 z-10 min-w-48 bg-white group-hover/row:bg-neutral-50">
                                <div className="flex flex-col">
                                    <span className="font-medium text-neutral-900">
                                        {r.lead_name || t('row.unknownLead')}
                                    </span>
                                    {r.lead_phone && (
                                        <span className="text-caption text-neutral-500">
                                            {r.lead_phone}
                                        </span>
                                    )}
                                </div>
                            </TableCell>
                            <TableCell>
                                {codeToWords(r.source_type ?? 'UNKNOWN')}
                            </TableCell>
                            <TableCell className="whitespace-nowrap">
                                <LeadStatusChip
                                    label={r.lead_status_label}
                                    color={r.lead_status_color}
                                />
                            </TableCell>
                            <TableCell className="whitespace-nowrap">
                                {r.counsellor_name ?? r.counsellor_user_id ?? (
                                    <span className="text-warning-700">{t('row.unassigned')}</span>
                                )}
                            </TableCell>
                            <TableCell className="whitespace-nowrap">
                                {fmtDateTime(r.submitted_at)}
                            </TableCell>
                        </TableRow>
                    ))}
                </TableBody>
            </Table>
    );
}

// ── Bits ───────────────────────────────────────────────────────────────

/** Pipeline-status chip with the per-institute catalog colour. */
function LeadStatusChip({ label, color }: { label: string | null; color: string | null }) {
    if (!label) return <span className="text-neutral-500">—</span>;
    return (
        <span className="inline-flex items-center gap-1.5 text-neutral-700">
            {/* Catalog colour from API — isolated dynamic style. */}
            <span
                className={cn('size-2.5 shrink-0 rounded-sm', !color && 'bg-primary-500')}
                style={color ? { backgroundColor: color } : undefined}
            />
            {label}
        </span>
    );
}

/** How many calls ended this way. A zero is grey, so the real counts stand out. */
function OutcomeCell({ value }: { value: number }) {
    return (
        <TableCell className={cn('text-end', value === 0 && 'text-neutral-500')}>
            {fmtNumber(value)}
        </TableCell>
    );
}
