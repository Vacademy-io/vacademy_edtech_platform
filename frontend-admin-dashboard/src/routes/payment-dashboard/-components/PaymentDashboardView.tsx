import { useMemo, useState } from 'react';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { ArrowRight, DownloadSimple } from '@phosphor-icons/react';
import { toast } from 'sonner';
import { Skeleton } from '@/components/ui/skeleton';
import { MyButton } from '@/components/design-system/button';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { InfoTip } from '@/components/design-system/info-tip';
import { PageHeader } from '@/components/design-system/page-header';
import { SectionCard } from '@/components/design-system/section-card';
import { Segmented } from '@/components/design-system/segmented';
import { DeltaText, percentDelta, Stat, StatStrip } from '@/components/design-system/stat-strip';
import { CHART, ChartLegend } from '@/components/design-system/charts/chart-kit';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { cn } from '@/lib/utils';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { getBrowserTimezoneOrUndefined } from '@/utils/timezone';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { fetchPaymentDashboard, type PaymentDashboard } from '@/services/payment-dashboard';
import { DateRangeDropdown } from '@/routes/manage-payments/-components/DateRangeDropdown';
import {
    rangeToLocalIsoWindow,
    resolvePreset,
    type DateRangeValue,
} from '@/routes/manage-payments/-utils/dateRange';
import {
    exportEntriesToCsv,
    fetchAllPaymentLogs,
    fetchInvoiceNumbersForEntries,
} from '@/routes/manage-payments/-utils/exportPaymentLogsCsv';
import {
    AGEING_LABELS,
    AGEING_ORDER,
    DASHBOARD_PERIODS,
    SOURCE_LABELS,
    batchParts,
    buildHighlights,
    collectionRate,
    formatCompact,
    formatFull,
    monthLabel,
    percentChange,
    resolveDashboardPeriod,
    toApiDateTime,
    toMethodSlices,
    type CourseRow,
    type DashboardPeriodKey,
    type Highlight,
} from '../-utils/dashboardMath';
import { BarList, FEE_PART, SegmentBar } from './DashboardParts';
import {
    CollectedTrend,
    CollectionCalendar,
    ForecastChart,
    RevenueByMonth,
    YearChart,
} from './DashboardCharts';
import { BatchesTable, CourseLeaderboard } from './DashboardTables';
import { nudgeAssistant } from '@/components/vacademy-assistant/page-ask';
import { formatDate } from '@/lib/formatters';

const ALL = '__all__';
/** Matches no batch — see packageSessionIds. */
const NO_BATCH = '__none__';

/** "1 Apr – 28 Sep 2026" from the API's UTC date-times, shown in the admin's own zone. */
const formatWindow = (start: string | null, end: string | null): string => {
    if (!end) return '';
    const fmt = (s: string, withYear: boolean) =>
        formatDate(`${s}Z`, { year: withYear ? 'numeric' : undefined });
    if (!start) return `All time to ${fmt(end, true)}`;
    const sameYear = start.slice(0, 4) === end.slice(0, 4);
    return `${fmt(start, !sameYear)} – ${fmt(end, true)}`;
};

const PERIOD_TABS: { key: DashboardPeriodKey; label: string }[] = [
    ...DASHBOARD_PERIODS,
    { key: 'custom', label: 'Custom' },
];

const HIGHLIGHT_STROKE: Record<Highlight['tone'], string> = {
    brand: 'bg-mark',
    info: 'bg-neutral-300',
    danger: 'bg-danger-500',
    success: 'bg-success-500',
};

export function PaymentDashboardView() {
    const navigate = useNavigate();
    const instituteDetails = useInstituteDetailsStore((s) => s.instituteDetails);
    const courseTerm = getTerminology(ContentTerms.Course, SystemTerms.Course);
    const batchTerm = getTerminology(ContentTerms.Batch, SystemTerms.Batch);

    const [period, setPeriod] = useState<DashboardPeriodKey>('fy');
    const [customRange, setCustomRange] = useState<DateRangeValue>(() => resolvePreset('30d'));
    const [courseId, setCourseId] = useState<string>(ALL);
    const [batchId, setBatchId] = useState<string>(ALL);
    // A course picked from the Courses table can be one the institute list does not carry (an
    // inactive batch, a faculty-limited list). Its batches come from the dashboard data instead.
    const [pickedCourse, setPickedCourse] = useState<CourseRow | null>(null);
    const [exporting, setExporting] = useState(false);

    // The window is fixed when the period is picked, so the query key does not tick with the clock.
    const window = useMemo(() => {
        if (period === 'custom') return rangeToLocalIsoWindow(customRange);
        const r = resolveDashboardPeriod(period);
        return { start: r.start ? toApiDateTime(r.start) : undefined, end: toApiDateTime(r.end) };
    }, [period, customRange]);

    const batches = useMemo(() => instituteDetails?.batches_for_sessions ?? [], [instituteDetails]);
    const courseOptions = useMemo(() => {
        const seen = new Map<string, string>();
        for (const b of batches) {
            if (b.package_dto?.id && !seen.has(b.package_dto.id)) {
                seen.set(b.package_dto.id, b.package_dto.package_name || 'Untitled');
            }
        }
        if (pickedCourse && !seen.has(pickedCourse.key))
            seen.set(pickedCourse.key, pickedCourse.name);
        return [
            { value: ALL, label: `All ${courseTerm.toLowerCase()}s` },
            ...[...seen.entries()]
                .map(([value, label]) => ({ value, label }))
                .sort((a, b) => a.label.localeCompare(b.label)),
        ];
    }, [batches, courseTerm, pickedCourse]);
    const courseBatches = useMemo(() => {
        if (courseId === ALL) return [];
        const out = new Map<string, string>();
        for (const b of batches) {
            if (b.package_dto?.id !== courseId) continue;
            out.set(b.id, batchParts(b.level?.level_name, b.session?.session_name));
        }
        if (pickedCourse?.key === courseId) {
            for (const b of pickedCourse.batches) if (!out.has(b.id)) out.set(b.id, b.label);
        }
        return [...out.entries()].map(([value, label]) => ({
            value,
            label: label || courseOptions.find((c) => c.value === courseId)?.label || batchTerm,
        }));
    }, [batches, batchTerm, courseId, pickedCourse, courseOptions]);
    const batchOptions = useMemo(
        () => [
            { value: ALL, label: `All ${batchTerm.toLowerCase()}es` },
            ...(courseId === ALL
                ? batches.map((b) => ({
                      value: b.id,
                      label: [
                          b.package_dto?.package_name,
                          batchParts(b.level?.level_name, b.session?.session_name),
                      ]
                          .filter(Boolean)
                          .join(' · '),
                  }))
                : courseBatches
            ).sort((a, b) => a.label.localeCompare(b.label)),
        ],
        [batches, batchTerm, courseId, courseBatches]
    );
    const packageSessionIds = useMemo(() => {
        if (batchId !== ALL) return [batchId];
        if (courseId === ALL) return undefined;
        const ids = courseBatches.map((b) => b.value);
        // An empty list means "no filter" to the API; a chosen course with no batches must show
        // nothing rather than the whole institute.
        return ids.length > 0 ? ids : [NO_BATCH];
    }, [batchId, courseId, courseBatches]);

    const request = useMemo(
        () => ({
            start_date_in_utc: window.start,
            end_date_in_utc: window.end,
            package_session_ids: packageSessionIds,
            // Normalised: some browsers report Asia/Calcutta, which Postgres rejects.
            time_zone: getBrowserTimezoneOrUndefined(),
        }),
        [window, packageSessionIds]
    );

    const { data, isLoading, isError, isFetching, refetch } = useQuery<PaymentDashboard>({
        queryKey: ['payment-dashboard', request],
        queryFn: () => fetchPaymentDashboard(request),
        staleTime: 60_000,
        // Balances change on Manage Payments (a payment recorded, a due date moved), so coming back
        // here asks again rather than showing the copy cached before the change.
        refetchOnMount: 'always',
        placeholderData: keepPreviousData,
        retry: false,
    });

    const handleExport = async () => {
        setExporting(true);
        nudgeAssistant('fees');
        try {
            const { entries } = await fetchAllPaymentLogs({
                sort_columns: { createdAt: 'DESC' },
                ...(window.start ? { start_date_in_utc: window.start } : {}),
                ...(window.end ? { end_date_in_utc: window.end } : {}),
                ...(packageSessionIds ? { package_session_ids: packageSessionIds } : {}),
            });
            if (entries.length === 0) {
                toast.info('No payment records to export for this period.');
                return;
            }
            const invoiceNumbers = await fetchInvoiceNumbersForEntries(
                getCurrentInstituteId(),
                entries
            );
            const count = exportEntriesToCsv(
                entries,
                instituteDetails?.institute_name,
                invoiceNumbers
            );
            toast.success(`Exported ${count.toLocaleString()} payment records.`);
        } catch (error) {
            console.error('Failed to export payment logs:', error);
            toast.error('Failed to export payment records. Please try again.');
        } finally {
            setExporting(false);
        }
    };

    const selectCourse = (id: string) => {
        setCourseId(id);
        setBatchId(ALL);
    };
    const selectCourseRow = (course: CourseRow) => {
        setPickedCourse(course);
        selectCourse(course.key);
    };

    return (
        <div className="space-y-5">
            <PageHeader
                title="Payment dashboard"
                description={
                    data ? (
                        <>
                            {formatWindow(data.period_start, data.period_end)}
                            {data.previous_start &&
                                data.previous_end &&
                                `, compared with ${formatWindow(
                                    data.previous_start,
                                    data.previous_end
                                )}`}
                        </>
                    ) : (
                        'Money collected, still owed and on its way'
                    )
                }
                actions={
                    <>
                        {isFetching && !isLoading && (
                            <span className="text-caption text-neutral-500">Updating…</span>
                        )}
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            onClick={handleExport}
                            disable={exporting}
                        >
                            <DownloadSimple size={16} />
                            {exporting ? 'Exporting…' : 'Export'}
                        </MyButton>
                    </>
                }
            />

            <div className="flex flex-wrap items-center gap-2">
                <Segmented
                    label="Period"
                    value={period}
                    onChange={setPeriod}
                    options={PERIOD_TABS.map((p) => ({ value: p.key, label: p.label }))}
                />
                {/* Only a custom period has dates to pick; the presets are the switch itself. */}
                {period === 'custom' && (
                    <DateRangeDropdown value={customRange} onChange={setCustomRange} />
                )}
                <div className="flex flex-1 flex-wrap items-center justify-end gap-2">
                    {(courseId !== ALL || batchId !== ALL) && (
                        <MyButton buttonType="text" scale="small" onClick={() => selectCourse(ALL)}>
                            Clear
                        </MyButton>
                    )}
                    <SearchableSelect
                        options={courseOptions}
                        value={courseId}
                        onChange={(v) => selectCourse(v || ALL)}
                        placeholder={`All ${courseTerm.toLowerCase()}s`}
                        searchPlaceholder={`Search ${courseTerm.toLowerCase()}`}
                        className="w-full sm:w-48"
                    />
                    <SearchableSelect
                        options={batchOptions}
                        value={batchId}
                        onChange={(v) => setBatchId(v || ALL)}
                        placeholder={`All ${batchTerm.toLowerCase()}es`}
                        searchPlaceholder={`Search ${batchTerm.toLowerCase()}`}
                        className="w-full sm:w-48"
                    />
                </div>
            </div>

            {isLoading ? (
                <DashboardSkeleton />
            ) : isError || !data ? (
                <ErrorState
                    title="The dashboard could not be loaded"
                    message="Check your connection and try again."
                    onRetry={() => refetch()}
                />
            ) : data.kpis.collected_all_time <= 0 &&
              data.kpis.outstanding <= 0 &&
              data.kpis.still_to_come <= 0 ? (
                <EmptyState
                    title="No payments yet"
                    description={
                        packageSessionIds
                            ? `No money has been collected or billed for this ${courseTerm.toLowerCase()} or ${batchTerm.toLowerCase()} yet.`
                            : 'Once learners start paying, their payments, dues and trends will appear here.'
                    }
                />
            ) : (
                <DashboardBody
                    data={data}
                    courseTerm={courseTerm}
                    batchTerm={batchTerm}
                    onSelectCourse={selectCourseRow}
                    onOpenManagePayments={() => navigate({ to: '/manage-payments' })}
                />
            )}
        </div>
    );
}

function DashboardBody({
    data,
    courseTerm,
    batchTerm,
    onSelectCourse,
    onOpenManagePayments,
}: {
    data: PaymentDashboard;
    courseTerm: string;
    batchTerm: string;
    onSelectCourse: (course: CourseRow) => void;
    onOpenManagePayments: () => void;
}) {
    const k = data.kpis;
    const cur = data.currency;
    const highlights = useMemo(() => buildHighlights(data), [data]);
    const methods = useMemo(() => toMethodSlices(data.methods), [data.methods]);
    const ageing = useMemo(
        () =>
            AGEING_ORDER.map((key) => data.ageing.find((a) => a.bucket === key))
                .filter((a): a is NonNullable<typeof a> => !!a && a.amount > 0)
                .map((a) => ({
                    key: a.bucket,
                    label: AGEING_LABELS[a.bucket] ?? a.bucket,
                    value: a.amount,
                    detail: `${a.learners} learner${a.learners === 1 ? '' : 's'}`,
                    tone: a.bucket === 'D0_30' ? ('warning' as const) : ('danger' as const),
                })),
        [data.ageing]
    );

    return (
        <div className="space-y-5">
            {/* Headline: what came in this period, and where the institute's fees stand today */}
            <div className="grid grid-cols-1 gap-5 xl:grid-cols-3">
                <CollectedHero data={data} className="xl:col-span-2" />
                <FeePosition data={data} onOpenManagePayments={onOpenManagePayments} />
            </div>

            <div className="grid grid-cols-1 gap-5 xl:grid-cols-3">
                <SectionCard
                    className="xl:col-span-2"
                    title="Revenue by month"
                    info="Money collected each month over the last 12 months, with the same month a year earlier as a line for comparison. Switch the tab to see paying learners or new paying learners instead."
                    description="Last 12 months, with the same month a year earlier"
                >
                    <RevenueByMonth months={data.months} currency={cur} />
                </SectionCard>
                <SectionCard
                    title="Highlights"
                    info="Short takeaways worked out from the figures on this page."
                    description="What stands out right now"
                >
                    {highlights.length === 0 ? (
                        <p className="py-6 text-center text-body text-neutral-500">
                            Nothing stands out yet.
                        </p>
                    ) : (
                        <ul className="flex flex-col gap-3.5">
                            {highlights.map((h) => (
                                <li key={h.text} className="flex gap-3">
                                    <span
                                        aria-hidden
                                        className={cn(
                                            'mt-0.5 h-4 w-1 shrink-0 -skew-x-12 rounded-full',
                                            HIGHLIGHT_STROKE[h.tone]
                                        )}
                                    />
                                    <p className="text-pretty text-body text-neutral-800">
                                        {h.text}
                                    </p>
                                </li>
                            ))}
                        </ul>
                    )}
                </SectionCard>
            </div>

            <div className="grid grid-cols-1 gap-5 xl:grid-cols-3">
                <SectionCard
                    className="xl:col-span-2"
                    title={`${courseTerm}s`}
                    info={`Money collected in the selected period for each ${courseTerm.toLowerCase()}. The bar is its whole fee position on active enrolments: collected so far, overdue, and still to come. When one payment covers several ${batchTerm.toLowerCase()}es, it is split evenly between them.`}
                    description={`Most collected in this period first. Click one to filter the page.`}
                >
                    <CourseLeaderboard
                        batches={data.batches}
                        currency={cur}
                        courseTerm={courseTerm}
                        onSelectCourse={onSelectCourse}
                    />
                </SectionCard>
                <SectionCard
                    title="Cash-flow forecast"
                    info="Unpaid instalments, invoices and renewals on active enrolments, grouped by the month they fall due. Overdue amounts are not included here."
                    description="Instalments and renewals falling due"
                    actions={
                        <MyButton buttonType="text" scale="small" onClick={onOpenManagePayments}>
                            Learners <ArrowRight size={14} />
                        </MyButton>
                    }
                >
                    <ForecastChart months={data.forecast} currency={cur} />
                    <ForecastSummary months={data.forecast} currency={cur} />
                </SectionCard>
            </div>

            <SectionCard
                title={`${batchTerm}es`}
                info={`Every ${batchTerm.toLowerCase()} with a payment in the period or money still owed, sorted by the money still to collect.`}
                description="Sorted by money still to collect"
            >
                <BatchesTable
                    batches={data.batches}
                    currency={cur}
                    courseTerm={courseTerm}
                    batchTerm={batchTerm}
                />
            </SectionCard>

            <div className="grid grid-cols-1 gap-5 xl:grid-cols-2">
                <SectionCard
                    title="Revenue by source"
                    info="Where the money in the selected period came from: online checkout (payment links, catalogue and invite pages), live class registration, payments recorded manually by an admin, or a sub-organisation."
                    description="How learners enrolled and paid"
                >
                    <BarList
                        rows={data.sources.map((s) => ({
                            key: s.key ?? 'OTHER',
                            label: SOURCE_LABELS[s.key ?? ''] ?? 'Other',
                            value: s.amount,
                            detail: `${s.payments.toLocaleString('en-IN')} payment${s.payments === 1 ? '' : 's'}`,
                        }))}
                        formatValue={(v) => formatCompact(v, cur)}
                        emptyText="No payments in this period."
                    />
                </SectionCard>
                <SectionCard
                    title="Payment methods"
                    info="How the money in the selected period was paid: the payment gateway, or offline when an admin recorded the payment."
                    description="How the money was paid"
                >
                    <BarList
                        rows={methods.map((m) => ({
                            key: m.label,
                            label: m.label,
                            value: m.amount,
                            detail: `${m.payments.toLocaleString('en-IN')} payment${m.payments === 1 ? '' : 's'}`,
                        }))}
                        formatValue={(v) => formatCompact(v, cur)}
                        emptyText="No payments in this period."
                    />
                </SectionCard>
            </div>

            <div className="grid grid-cols-1 gap-5 xl:grid-cols-2">
                <SectionCard
                    title="Overdue ageing"
                    info="Overdue money grouped by how long ago it fell due. The older the balance, the harder it usually is to collect."
                    description={
                        k.overdue > 0
                            ? `${formatCompact(k.overdue, cur)} overdue from ${k.learners_overdue} learner${k.learners_overdue === 1 ? '' : 's'}`
                            : 'Nothing is overdue'
                    }
                    actions={
                        k.overdue > 0 ? (
                            <MyButton
                                buttonType="text"
                                scale="small"
                                onClick={onOpenManagePayments}
                            >
                                Follow up <ArrowRight size={14} />
                            </MyButton>
                        ) : undefined
                    }
                >
                    {ageing.length === 0 ? (
                        <EmptyState
                            compact
                            title="Nothing is overdue right now"
                            description="Every instalment and renewal due so far has been paid."
                        />
                    ) : (
                        <BarList
                            rows={ageing}
                            formatValue={(v) => formatCompact(v, cur)}
                            emptyText="Nothing is overdue right now."
                        />
                    )}
                </SectionCard>
                <SectionCard
                    title="Year over year"
                    info="Money collected in each financial year (April to March). Years before the first payment are left out."
                    description="Collected per financial year"
                >
                    <YearChart years={data.years} currency={cur} />
                </SectionCard>
            </div>

            <SectionCard
                title="Collection calendar"
                info="Money received on each day over the last 26 weeks. Darker squares are days with more money in."
                description="Money received per day, last 26 weeks"
            >
                <CollectionCalendar days={data.days} currency={cur} />
            </SectionCard>
        </div>
    );
}

/** Under the forecast chart: the total still expected and the next month money is due in. */
function ForecastSummary({
    months,
    currency,
}: {
    months: PaymentDashboard['forecast'];
    currency: string | null;
}) {
    const total = months.reduce((s, m) => s + m.amount, 0);
    const next = months.find((m) => m.month && m.amount > 0);
    if (total <= 0) return null;
    return (
        <StatStrip
            columns={next?.month ? 2 : 1}
            compact
            joined
            className="mt-4 border-t border-neutral-200"
        >
            <Stat label="Expected in all" value={formatCompact(total, currency)} />
            {next?.month && (
                <Stat
                    label={`Next, ${monthLabel(next.month, true)}`}
                    value={formatCompact(next.amount, currency)}
                    hint={`${next.learners} learner${next.learners === 1 ? '' : 's'}`}
                />
            )}
        </StatStrip>
    );
}

/**
 * The headline: money collected in the period, how it compares with a year earlier, the
 * payments and learners behind it, and the 12-month trend.
 */
function CollectedHero({ data, className }: { data: PaymentDashboard; className?: string }) {
    const k = data.kpis;
    const cur = data.currency;
    const compared = k.previous_collected !== null;
    const change = percentChange(k.collected, k.previous_collected);
    const delta = percentDelta(change);
    const lastYear = data.months.slice(-24, -12).some((m) => m.collected > 0);
    return (
        <SectionCard
            className={className}
            title="Collected"
            info="Money received in the selected period from successful payments. Failed or abandoned payment attempts are not counted."
            flush
        >
            <div className="px-4 py-4 md:px-5">
                <div className="flex flex-wrap items-baseline gap-x-3 gap-y-1">
                    <span className="text-display text-neutral-900">
                        {formatFull(k.collected, cur)}
                    </span>
                    {delta && <DeltaText delta={delta} className="text-body" />}
                </div>
                <p className="mt-1 text-body text-neutral-600">
                    {!compared
                        ? 'All time'
                        : change === null
                          ? 'Nothing was collected in the same period a year earlier'
                          : `${formatCompact(k.previous_collected ?? 0, cur)} in the same period a year earlier`}
                </p>
            </div>
            <StatStrip columns={3} compact className="border-y border-neutral-200">
                <Stat
                    label="Payments"
                    value={k.payments}
                    delta={percentDelta(percentChange(k.payments, k.previous_payments))}
                />
                <Stat
                    label="Paying learners"
                    info="Distinct learners who made at least one successful payment in the selected period."
                    value={k.paying_learners}
                    delta={percentDelta(
                        percentChange(k.paying_learners, k.previous_paying_learners)
                    )}
                />
                <Stat
                    label="New payers"
                    info="Learners whose first ever payment to your institute was in the selected period."
                    value={k.new_paying_learners}
                    delta={percentDelta(
                        percentChange(k.new_paying_learners, k.previous_new_paying_learners)
                    )}
                />
            </StatStrip>
            <div className="px-4 pb-3 pt-4 md:px-5">
                <div className="mb-2 flex flex-wrap items-center justify-between gap-2">
                    <span className="text-caption text-neutral-600">
                        Collected per month, last 12 months
                    </span>
                    {lastYear && (
                        <ChartLegend
                            items={[
                                { key: 'now', label: 'This year', color: CHART.brand },
                                { key: 'before', label: 'A year earlier', color: CHART.previous },
                            ]}
                        />
                    )}
                </div>
                <CollectedTrend months={data.months} currency={cur} />
            </div>
        </SectionCard>
    );
}

/**
 * Where the institute's fees stand today, whatever period is picked: how much of the fee on its
 * enrolments is in, and what is overdue, due soon and still to come.
 */
function FeePosition({
    data,
    onOpenManagePayments,
}: {
    data: PaymentDashboard;
    onOpenManagePayments: () => void;
}) {
    const k = data.kpis;
    const cur = data.currency;
    const rate = collectionRate(k.collected_all_time, k.outstanding);
    const notYetDue = Math.max(0, k.outstanding - k.overdue);
    const learners = (n: number) => `${n.toLocaleString('en-IN')} learner${n === 1 ? '' : 's'}`;
    const rows = [
        {
            key: 'overdue',
            label: 'Overdue',
            info: 'Instalments, renewals and invoices whose due date has passed and are still unpaid.',
            amount: k.overdue,
            detail: learners(k.learners_overdue),
            bad: k.overdue > 0,
        },
        {
            key: 'soon',
            label: `Due in next ${k.upcoming_days} days`,
            info: `Unpaid instalments, renewals and invoices falling due within the next ${k.upcoming_days} days.`,
            amount: k.due_soon,
            detail: learners(k.learners_due_soon),
            bad: false,
        },
        {
            key: 'later',
            label: 'Still to come',
            info: 'Everything scheduled that has not fallen due yet: future instalments and invoices, and renewals within the next 30 days.',
            amount: k.still_to_come,
            detail: learners(k.learners_still_to_come),
            bad: false,
        },
    ];
    return (
        <SectionCard
            title="Fee position"
            info="Where the fees on your active enrolments stand today. This does not change with the period picked above."
            actions={<span className="text-caption text-neutral-500">As of today</span>}
            flush
            footer={
                <MyButton buttonType="text" scale="small" onClick={onOpenManagePayments}>
                    Open Manage Payments <ArrowRight size={14} />
                </MyButton>
            }
        >
            <div className="px-4 py-4 md:px-5">
                <div className="flex items-baseline gap-2">
                    <span className="text-h1 text-neutral-900">
                        {rate === null ? '—' : `${rate.toFixed(1)}%`}
                    </span>
                    <span className="flex items-center gap-1 text-body text-neutral-600">
                        collected
                        <InfoTip text="Everything collected so far, divided by that plus what is still owed (overdue amounts and unpaid instalments or invoices). Subscription renewals that have not fallen due yet are not counted." />
                    </span>
                </div>
                <SegmentBar
                    className="mt-3"
                    segments={[
                        { key: 'in', value: k.collected_all_time, className: FEE_PART.collected },
                        { key: 'overdue', value: k.overdue, className: FEE_PART.overdue },
                        { key: 'owed', value: notYetDue, className: FEE_PART.toCome },
                    ]}
                />
                <p className="mt-2 text-caption text-neutral-600">
                    {formatCompact(k.collected_all_time, cur)} collected,{' '}
                    {formatCompact(k.outstanding, cur)} still owed
                </p>
            </div>
            <dl className="divide-y divide-neutral-200 border-t border-neutral-200">
                {rows.map((r) => (
                    <div
                        key={r.key}
                        className="flex items-center justify-between gap-3 px-4 py-3 md:px-5"
                    >
                        <dt className="min-w-0">
                            <span className="flex items-center gap-1.5 text-body text-neutral-800">
                                {r.label}
                                <InfoTip text={r.info} />
                            </span>
                            <span className="text-caption text-neutral-500">{r.detail}</span>
                        </dt>
                        <dd
                            className={cn(
                                'shrink-0 text-subtitle font-semibold',
                                r.bad ? 'text-danger-600' : 'text-neutral-900'
                            )}
                        >
                            {formatCompact(r.amount, cur)}
                        </dd>
                    </div>
                ))}
            </dl>
        </SectionCard>
    );
}

function DashboardSkeleton() {
    return (
        <div className="space-y-5">
            <div className="grid grid-cols-1 gap-5 xl:grid-cols-3">
                <Skeleton className="h-80 rounded-xl xl:col-span-2" />
                <Skeleton className="h-80 rounded-xl" />
            </div>
            <div className="grid grid-cols-1 gap-5 xl:grid-cols-3">
                <Skeleton className="h-96 rounded-xl xl:col-span-2" />
                <Skeleton className="h-96 rounded-xl" />
            </div>
            <Skeleton className="h-72 rounded-xl" />
        </div>
    );
}
