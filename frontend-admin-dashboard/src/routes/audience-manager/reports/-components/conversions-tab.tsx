/**
 * Reports Center — Conversions tab.
 *
 * Leads converted in the window (GET /v1/reports/conversions): a conversion is a lead's enrolment
 * into a course whose "count enrolment as conversion" setting is on, dated by the enrolment. KPI
 * strip, a per-counsellor summary, and the lead-level rows behind it. Clicking a counsellor narrows
 * the lead list to their leads; both tables export to CSV.
 *
 * The lead list shows admissions, not enrolments: a student's courses of one month (a course
 * package) are one row with the fees added up, as the Admissions tab counts them.
 */
import { useMemo, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { X } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { useLeadTerminology } from '@/hooks/use-lead-terminology';
import { ReportLeadName } from './report-lead-name';
import {
    conversionsQueryKey,
    fetchConversions,
    type ConversionCounsellorRow,
} from '../-services/get-conversion-reports';
import { groupConversionAdmissions } from './conversion-admissions';
import {
    csvDateTime,
    EmptyHint,
    ExportWithColumnPickerButton,
    fmtDateTime,
    fmtNumber,
    fmtPct,
    ReportErrorState,
    ReportSection,
    type ReportTabProps,
    ReportTabSkeleton,
    SortableHeader,
} from './report-shared';
import {
    FeeCell,
    InstallmentsCell,
    NextInstallmentCell,
    PaidCell,
    feeCsvHeaders,
    feeCsvValues,
} from './conversion-fee-cells';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { codeToWords } from '@/lib/formatters';

type CounsellorSortKey = 'name' | 'converted_leads' | 'admissions' | 'enrolments';
type LeadSortKey =
    | 'lead_name'
    | 'course_name'
    | 'enrolled_at'
    | 'counsellor_name'
    | 'campaign_name'
    | 'source_type'
    | 'fee'
    | 'paid'
    | 'next_due_date';

/** Local key for the "no counsellor" row — user_id is null there. */
const UNASSIGNED = '__unassigned__';
const PAGE_SIZE = 100;

const counsellorKey = (userId: string | null) => userId ?? UNASSIGNED;
export function ConversionsTab({
    instituteId,
    fromDate,
    toDate,
    teamId,
    counsellorUserId,
}: ReportTabProps) {
    const { t } = useTranslation('audienceManagerConversionsTab');
    // What the institute calls the campaign type (I2CAN: "Source") — set in Lead Settings.
    const { campaignType: sourceLabel } = useLeadTerminology();
    const params = { instituteId, fromDate, toDate, teamId, counsellorUserId };
    const query = useQuery({
        queryKey: conversionsQueryKey(params),
        queryFn: () => fetchConversions(params),
        enabled: !!instituteId,
        staleTime: 60_000,
        retry: false,
    });

    const [cslSort, setCslSort] = useState<CounsellorSortKey>('converted_leads');
    const [cslDir, setCslDir] = useState<'asc' | 'desc'>('desc');
    const [leadSort, setLeadSort] = useState<LeadSortKey>('enrolled_at');
    const [leadDir, setLeadDir] = useState<'asc' | 'desc'>('desc');
    const [selected, setSelected] = useState<string | null>(null);
    const [visible, setVisible] = useState(PAGE_SIZE);
    const leadsRef = useRef<HTMLDivElement>(null);

    const unassignedLabel = t('unassigned');

    const counsellors = useMemo(
        () =>
            sortRows(
                (query.data?.by_counsellor ?? []).map(
                    (r): ConversionCounsellorRow & { name: string } => ({
                        ...r,
                        name: r.user_id == null ? unassignedLabel : r.name ?? r.user_id,
                    })
                ),
                cslSort,
                cslDir
            ),
        [query.data, cslSort, cslDir, unassignedLabel]
    );
    const leads = useMemo(() => {
        const all = query.data?.leads ?? [];
        const filtered =
            selected == null ? all : all.filter((r) => counsellorKey(r.counsellor_id) === selected);
        return sortRows(groupConversionAdmissions(filtered), leadSort, leadDir);
    }, [query.data, selected, leadSort, leadDir]);
    // An API without the admissions count (older backend): count the admission rows instead.
    const admissionRowCount = useMemo(
        () => groupConversionAdmissions(query.data?.leads ?? []).length,
        [query.data]
    );

    if (query.isLoading) return <ReportTabSkeleton />;
    if (query.isError)
        return <ReportErrorState error={query.error} onRetry={() => query.refetch()} />;

    const totals = query.data?.totals ?? { converted_leads: 0, admissions: 0, enrolments: 0 };
    const truncated = query.data?.leads_truncated ?? false;
    const currency = query.data?.currency ?? 'INR';
    const credited = counsellors.filter((r) => r.user_id != null).length;
    const selectedRow = counsellors.find((r) => counsellorKey(r.user_id) === selected);

    const toggleCsl = (k: CounsellorSortKey) => {
        if (cslSort === k) setCslDir((d) => (d === 'asc' ? 'desc' : 'asc'));
        else {
            setCslSort(k);
            setCslDir(k === 'name' ? 'asc' : 'desc');
        }
    };
    const toggleLead = (k: LeadSortKey) => {
        if (leadSort === k) setLeadDir((d) => (d === 'asc' ? 'desc' : 'asc'));
        else {
            setLeadSort(k);
            setLeadDir(k === 'enrolled_at' || k === 'fee' || k === 'paid' ? 'desc' : 'asc');
        }
    };
    const selectCounsellor = (key: string) => {
        const selecting = selected !== key;
        setSelected(selecting ? key : null);
        setVisible(PAGE_SIZE);
        // Picking a counsellor filters the lead list below — take the admin straight to it.
        if (selecting)
            requestAnimationFrame(() =>
                leadsRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' })
            );
    };

    return (
        <div className="flex flex-col gap-6">
            <StatStrip columns={3}>
                <Stat
                    label={t('column.convertedLeads')}
                    value={fmtNumber(totals.converted_leads)}
                    hint={t('kpi.convertedSub')}
                />
                <Stat
                    label={t('column.admissions')}
                    value={fmtNumber(totals.admissions ?? admissionRowCount)}
                    hint={t('kpi.admissionsSub', { count: totals.enrolments })}
                />
                <Stat label={t('kpi.counsellors')} value={fmtNumber(credited)} />
            </StatStrip>

            <ReportSection
                title={t('byCounsellor.title')}
                actions={
                    <ExportWithColumnPickerButton
                        filename={`conversions-by-counsellor_${fromDate}_${toDate}.csv`}
                        disabled={counsellors.length === 0}
                        getHeadersAndRows={() => ({
                            headers: [
                                t('column.counsellor'),
                                t('column.convertedLeads'),
                                t('column.admissions'),
                                t('column.enrolments'),
                                t('column.share'),
                            ],
                            rows: counsellors.map((r) => [
                                r.name,
                                r.converted_leads,
                                r.admissions,
                                r.enrolments,
                                share(r.converted_leads, totals.converted_leads),
                            ]),
                        })}
                    />
                }
            >
                {counsellors.length === 0 ? (
                    <EmptyHint message={t('empty.noConversions')} />
                ) : (
                    <Table flush>
                            <TableHeader>
                                <TableRow className="whitespace-nowrap">
                                    <SortableHeader
                                        label={t('column.counsellor')}
                                        sortKey="name"
                                        current={cslSort}
                                        dir={cslDir}
                                        onClick={toggleCsl}
                                        align="left"
                                    />
                                    <SortableHeader
                                        label={t('column.convertedLeads')}
                                        sortKey="converted_leads"
                                        current={cslSort}
                                        dir={cslDir}
                                        onClick={toggleCsl}
                                    />
                                    <SortableHeader
                                        label={t('column.admissions')}
                                        sortKey="admissions"
                                        current={cslSort}
                                        dir={cslDir}
                                        onClick={toggleCsl}
                                    />
                                    <SortableHeader
                                        label={t('column.enrolments')}
                                        sortKey="enrolments"
                                        current={cslSort}
                                        dir={cslDir}
                                        onClick={toggleCsl}
                                    />
                                    <TableHead className="text-end">{t('column.share')}</TableHead>
                                </TableRow>
                            </TableHeader>
                            <TableBody>
                                {counsellors.map((r) => {
                                    const key = counsellorKey(r.user_id);
                                    return (
                                        <TableRow
                                            key={key}
                                            onClick={() => selectCounsellor(key)}
                                            title={t('byCounsellor.rowHint')}
                                            className={cn(
                                                'cursor-pointer',
                                                selected === key && 'bg-primary-50'
                                            )}
                                        >
                                            <TableCell
                                                className={cn(
                                                    'font-medium',
                                                    r.user_id == null
                                                        ? 'italic text-neutral-500'
                                                        : 'text-neutral-900'
                                                )}
                                            >
                                                {r.name}
                                            </TableCell>
                                            <TableCell className="text-end font-semibold">
                                                {fmtNumber(r.converted_leads)}
                                            </TableCell>
                                            <TableCell className="text-end">
                                                {fmtNumber(r.admissions)}
                                            </TableCell>
                                            <TableCell className="text-end">
                                                {fmtNumber(r.enrolments)}
                                            </TableCell>
                                            <TableCell className="text-end">
                                                {fmtPct(share(r.converted_leads, totals.converted_leads))}
                                            </TableCell>
                                        </TableRow>
                                    );
                                })}
                            </TableBody>
                        </Table>
                )}
            </ReportSection>

            <div ref={leadsRef} className="scroll-mt-4">
                <ReportSection
                    title={t('leads.title')}
                    actions={
                        <ExportWithColumnPickerButton
                            filename={`converted-leads_${fromDate}_${toDate}.csv`}
                            disabled={leads.length === 0}
                            getHeadersAndRows={() => ({
                                headers: [
                                    t('column.lead'),
                                    t('column.phone'),
                                    t('column.email'),
                                    t('column.courses'),
                                    t('column.enrolledAt'),
                                    t('column.enrolmentStatus'),
                                    t('column.counsellor'),
                                    t('column.campaign'),
                                    sourceLabel,
                                    ...feeCsvHeaders(t),
                                ],
                                rows: leads.map((r) => [
                                    r.lead_name ?? r.user_id,
                                    r.phone,
                                    r.email,
                                    r.course_name,
                                    csvDateTime(r.enrolled_at),
                                    r.enrolment_status,
                                    r.counsellor_id == null ? unassignedLabel : r.counsellor_name,
                                    r.campaign_name,
                                    r.source_type,
                                    ...feeCsvValues(r.money),
                                ]),
                            })}
                        />
                    }
                >
                    {selectedRow && (
                        <div className="flex items-center gap-2">
                            <span className="inline-flex items-center gap-1 rounded-full bg-primary-50 px-2 py-0.5 text-caption font-medium text-primary-700">
                                {t('leads.filteredBy', { name: selectedRow.name })}
                                <button
                                    type="button"
                                    onClick={() => setSelected(null)}
                                    aria-label={t('leads.clearFilter')}
                                    className="rounded-full hover:bg-primary-100"
                                >
                                    <X size={11} weight="bold" />
                                </button>
                            </span>
                        </div>
                    )}
                    {truncated && (
                        <p className="text-caption text-warning-700">{t('leads.truncated', { count: 5000 })}</p>
                    )}
                    {leads.length === 0 ? (
                        <EmptyHint message={t('empty.noConversions')} />
                    ) : (
                        <>
                            <Table flush>
                                    <TableHeader>
                                        <TableRow className="whitespace-nowrap">
                                            <SortableHeader
                                                label={t('column.lead')}
                                                sortKey="lead_name"
                                                current={leadSort}
                                                dir={leadDir}
                                                onClick={toggleLead}
                                                align="left"
                                            />
                                            <SortableHeader
                                                label={t('column.courses')}
                                                sortKey="course_name"
                                                current={leadSort}
                                                dir={leadDir}
                                                onClick={toggleLead}
                                                align="left"
                                            />
                                            <SortableHeader
                                                label={t('column.enrolledAt')}
                                                sortKey="enrolled_at"
                                                current={leadSort}
                                                dir={leadDir}
                                                onClick={toggleLead}
                                                align="left"
                                            />
                                            <SortableHeader
                                                label={t('column.counsellor')}
                                                sortKey="counsellor_name"
                                                current={leadSort}
                                                dir={leadDir}
                                                onClick={toggleLead}
                                                align="left"
                                            />
                                            <SortableHeader
                                                label={t('column.campaign')}
                                                sortKey="campaign_name"
                                                current={leadSort}
                                                dir={leadDir}
                                                onClick={toggleLead}
                                                align="left"
                                            />
                                            <SortableHeader
                                                label={sourceLabel}
                                                sortKey="source_type"
                                                current={leadSort}
                                                dir={leadDir}
                                                onClick={toggleLead}
                                                align="left"
                                            />
                                            <SortableHeader
                                                label={t('column.fee')}
                                                sortKey="fee"
                                                current={leadSort}
                                                dir={leadDir}
                                                onClick={toggleLead}
                                            />
                                            <SortableHeader
                                                label={t('column.paid')}
                                                sortKey="paid"
                                                current={leadSort}
                                                dir={leadDir}
                                                onClick={toggleLead}
                                            />
                                            <TableHead className="text-end">
                                                {t('column.installments')}
                                            </TableHead>
                                            <SortableHeader
                                                label={t('column.nextInstallment')}
                                                sortKey="next_due_date"
                                                current={leadSort}
                                                dir={leadDir}
                                                onClick={toggleLead}
                                            />
                                        </TableRow>
                                    </TableHeader>
                                    <TableBody>
                                        {leads.slice(0, visible).map((r) => (
                                            <TableRow
                                                key={r.key}
                                                className="[&>td]:align-top"
                                            >
                                                <TableCell className="min-w-48">
                                                    <ReportLeadName
                                                        lead={{
                                                            userId: r.user_id,
                                                            name: r.lead_name,
                                                            phone: r.phone,
                                                            email: r.email,
                                                        }}
                                                        contact={r.phone ?? r.email}
                                                    />
                                                </TableCell>
                                                <TableCell className="min-w-56">
                                                    {r.course_name ?? '—'}
                                                    {r.course_count > 1 && (
                                                        <div className="text-xs text-neutral-500">
                                                            {t('leads.courseCount', {
                                                                count: r.course_count,
                                                            })}
                                                        </div>
                                                    )}
                                                </TableCell>
                                                <TableCell className="whitespace-nowrap">
                                                    {fmtDateTime(r.enrolled_at)}
                                                </TableCell>
                                                <TableCell
                                                    className={cn(
                                                        'whitespace-nowrap',
                                                        r.counsellor_id == null
                                                            ? 'italic text-neutral-500'
                                                            : 'text-neutral-800'
                                                    )}
                                                >
                                                    {r.counsellor_id == null
                                                        ? unassignedLabel
                                                        : r.counsellor_name ?? r.counsellor_id}
                                                </TableCell>
                                                <TableCell>
                                                    {r.campaign_name ?? '—'}
                                                </TableCell>
                                                <TableCell>
                                                    {codeToWords(r.source_type) || '—'}
                                                </TableCell>
                                                <TableCell className="whitespace-nowrap text-end">
                                                    <FeeCell fee={r.money} currency={currency} />
                                                </TableCell>
                                                <TableCell className="whitespace-nowrap text-end">
                                                    <PaidCell fee={r.money} currency={currency} />
                                                </TableCell>
                                                <TableCell className="text-end">
                                                    <InstallmentsCell fee={r.money} />
                                                </TableCell>
                                                <TableCell className="text-end">
                                                    <NextInstallmentCell
                                                        fee={r.money}
                                                        currency={currency}
                                                    />
                                                </TableCell>
                                            </TableRow>
                                        ))}
                                    </TableBody>
                                </Table>
                            {leads.length > visible && (
                                <button
                                    type="button"
                                    onClick={() => setVisible((v) => v + PAGE_SIZE)}
                                    className="self-center rounded-md border border-neutral-200 px-3 py-1 text-xs text-neutral-700 hover:bg-neutral-50"
                                >
                                    {t('leads.showMore', { shown: visible, total: leads.length })}
                                </button>
                            )}
                        </>
                    )}
                    <p className="text-caption text-neutral-500">
                        {t('leads.grouped')} {t('leads.footnote')}
                    </p>
                </ReportSection>
            </div>
        </div>
    );
}

function share(part: number, total: number): number | null {
    return total > 0 ? Math.round((part * 1000) / total) / 10 : null;
}

/** Generic null-aware sort shared by both tables. */
function sortRows<T, K extends keyof T>(rows: T[], key: K, dir: 'asc' | 'desc'): T[] {
    const list = [...rows];
    list.sort((a, b) => {
        const av = a[key] as unknown;
        const bv = b[key] as unknown;
        if (av == null && bv == null) return 0;
        if (av == null) return 1;
        if (bv == null) return -1;
        if (typeof av === 'number' && typeof bv === 'number')
            return dir === 'asc' ? av - bv : bv - av;
        const s = String(av).localeCompare(String(bv));
        return dir === 'asc' ? s : -s;
    });
    return list;
}
