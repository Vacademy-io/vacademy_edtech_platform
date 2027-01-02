import { useTranslation } from 'react-i18next';
import { Info } from '@phosphor-icons/react';
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { Skeleton } from '@/components/ui/skeleton';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { getInstituteId } from '@/constants/helper';
import { cn } from '@/lib/utils';
import {
    useInstituteStorageUsage,
    type AllowanceStatus,
    type CategoryUsage,
    type InstituteStorageUsage,
} from '../-services/storage-usage';
import { SectionCard } from '@/components/design-system/section-card';
import { PageHeader } from '@/components/design-system/page-header';
import { CHART, chartAxis, chartGrid, chartMargin, ChartTooltip } from '@/components/design-system/charts/chart-kit';
import { BarRow } from '@/components/design-system/bar-row';
import { ErrorState } from '@/components/design-system/empty-state';
import { Meter } from '@/components/design-system/meter';
import { Stat, StatStrip, StatStripSkeleton } from '@/components/design-system/stat-strip';
import { formatDate } from '@/lib/formatters';

const GB = 1024 ** 3;

const CATEGORY_LABELS: Record<string, string> = {
    RECORDING: 'Live class recordings',
    VIDEO: 'Videos',
    AUDIO: 'Audio',
    DOCUMENT: 'Documents',
    IMAGE: 'Images',
    OTHER: 'Other files',
};

function formatBytes(bytes: number, locale: string): string {
    const units = ['B', 'KB', 'MB', 'GB', 'TB'];
    let value = bytes;
    let unit = 0;
    while (value >= 1024 && unit < units.length - 1) {
        value /= 1024;
        unit++;
    }
    return `${value.toLocaleString(locale, { maximumFractionDigits: unit >= 3 ? 2 : 0 })} ${units[unit]}`;
}

const dayText = (date: string, locale: string) =>
    formatDate(`${date}T00:00:00`, { year: undefined });

function CategoryBreakdown({ rows, total, locale, countLabel }: {
    rows: CategoryUsage[];
    total: number;
    locale: string;
    countLabel: string;
}) {
    if (rows.length === 0) {
        return <p className="text-body text-neutral-600">Nothing measured yet.</p>;
    }
    return (
        <div className="-my-1.5 flex flex-col">
            {rows.map((row) => (
                <BarRow
                    key={row.category}
                    stacked
                    label={CATEGORY_LABELS[row.category] ?? row.category}
                    value={row.bytes}
                    max={total}
                    display={formatBytes(row.bytes, locale)}
                    hint={`${row.count.toLocaleString(locale)} ${countLabel}`}
                />
            ))}
        </div>
    );
}

function formatMoney(amount: number, currency: string, locale: string): string {
    if (currency === 'CREDITS') {
        return `${amount.toLocaleString(locale, { maximumFractionDigits: 2 })} credits`;
    }
    try {
        return amount.toLocaleString(locale, { style: 'currency', currency, maximumFractionDigits: 2 });
    } catch {
        return `${currency} ${amount.toLocaleString(locale, { maximumFractionDigits: 2 })}`;
    }
}

function formatGb(gb: number, locale: string): string {
    return `${gb.toLocaleString(locale, { maximumFractionDigits: 2 })} GB`;
}

function monthName(month: string, locale: string): string {
    return new Date(`${month}-01T00:00:00`).toLocaleDateString(locale, { month: 'long', year: 'numeric' });
}

function AllowanceMeter({ label, usedBytes, includedGb, extraBytes, charge, rateText, currency, locale }: {
    label: string;
    usedBytes: number;
    includedGb: number;
    extraBytes: number;
    charge: number;
    rateText: string;
    currency: string;
    locale: string;
}) {
    const usedGb = usedBytes / GB;
    const over = extraBytes > 0;
    return (
        <div className="flex flex-col gap-1.5">
            <div className="flex items-baseline justify-between gap-2 text-body">
                <span className="text-neutral-800">{label}</span>
                <span className="text-neutral-600">
                    <span className="font-semibold tabular-nums text-neutral-900">
                        {formatBytes(usedBytes, locale)}
                    </span>{' '}
                    of {formatGb(includedGb, locale)} included
                </span>
            </div>
            <Meter
                value={over ? 1 : usedGb}
                max={over ? 1 : includedGb}
                tone={over ? 'danger' : 'brand'}
            />
            <p className={cn('text-caption', over ? 'text-danger-600' : 'text-neutral-500')}>
                {over
                    ? `${formatBytes(extraBytes, locale)} over the plan, ${formatMoney(charge, currency, locale)} extra`
                    : `${formatGb(Math.max(0, includedGb - usedGb), locale)} left`}
                {`, then ${rateText}`}
            </p>
        </div>
    );
}

/** Included storage and bandwidth, what is used, and the extra charge so far. */
function AllowanceCard({ current, previous, previousCharge, locale }: {
    current: AllowanceStatus;
    previous: AllowanceStatus | null | undefined;
    previousCharge: InstituteStorageUsage['previous_month_charge'];
    locale: string;
}) {
    const cur = current.currency;
    return (
        <SectionCard
            title={<>Your plan, {monthName(current.month, locale)}</>}
            description={<>Your plan includes {formatGb(current.included_storage_gb + current.addon_storage_gb, locale)} of
                storage
                {current.addon_storage_gb > 0 &&
                    ` (with a ${formatGb(current.addon_storage_gb, locale)} storage pack at ${formatMoney(current.addon_price, cur, locale)} a month)`}{' '}
                and {formatGb(current.included_bandwidth_gb, locale)} of bandwidth a month. Anything above that is
                charged per GB
                {cur === 'CREDITS' ? ' from your credits, once a month' : ''}. Videos and files never stop
                playing.</>}
            bodyClassName="flex flex-col gap-5"
        >
                <AllowanceMeter
                    label="Storage (average this month)"
                    usedBytes={current.storage_average_bytes}
                    includedGb={current.included_storage_gb + current.addon_storage_gb}
                    extraBytes={current.storage_extra_bytes}
                    charge={current.storage_charge}
                    rateText={`${formatMoney(current.storage_rate_per_gb, cur, locale)} per extra GB a month`}
                    currency={cur}
                    locale={locale}
                />
                <AllowanceMeter
                    label="Bandwidth this month"
                    usedBytes={current.bandwidth_bytes}
                    includedGb={current.included_bandwidth_gb}
                    extraBytes={current.bandwidth_extra_bytes}
                    charge={current.bandwidth_charge}
                    rateText={`${formatMoney(current.bandwidth_rate_per_gb, cur, locale)} per extra GB`}
                    currency={cur}
                    locale={locale}
                />
                <div className="flex flex-wrap items-baseline justify-between gap-2 border-t pt-4">
                    <div>
                        <p className="text-sm font-medium">
                            {current.addon_price > 0 ? 'Charge so far this month (incl. storage pack)' : 'Extra charge so far this month'}
                        </p>
                        <p className="text-xs text-muted-foreground">
                            An estimate from usage up to last night. Storage counts the month's average, so a large
                            upload late in the month adds only part of its size.
                            {current.charged_to_wallet
                                ? ' Taken from your credits in the first days of next month.'
                                : current.currency === 'CREDITS' && current.charge_from_month
                                  ? ` Charging starts with ${monthName(current.charge_from_month, locale)}; nothing is taken for this month.`
                                  : ''}
                        </p>
                    </div>
                    <p className="text-h2 tabular-nums text-neutral-900">
                        {formatMoney(current.total_charge, cur, locale)}
                    </p>
                </div>
                {previousCharge && previousCharge.status === 'CHARGED' && (
                    <p className="text-sm text-muted-foreground">
                        {monthName(previousCharge.month, locale)}:{' '}
                        {previousCharge.credits > 0
                            ? `${formatMoney(previousCharge.credits, 'CREDITS', locale)} taken from your credits.`
                            : 'within your plan, nothing taken.'}
                    </p>
                )}
                {previous && !(previousCharge && previousCharge.status === 'CHARGED') && (
                    <p className="text-sm text-muted-foreground">
                        {monthName(previous.month, locale)}:{' '}
                        {previous.total_charge > 0
                            ? `${formatMoney(previous.total_charge, previous.currency, locale)} extra (storage ${formatMoney(previous.storage_charge, previous.currency, locale)}, bandwidth ${formatMoney(previous.bandwidth_charge, previous.currency, locale)})`
                            : 'within your plan, no extra charge'}
                        .
                    </p>
                )}
            </SectionCard>
    );
}

/**
 * Settings → Storage & Bandwidth: what this institute stores with us and how much its
 * learners download or stream. Read-only; numbers refresh once a night.
 */
export default function StorageUsageSettings() {
    const { i18n } = useTranslation();
    const locale = i18n.language || 'en';
    const instituteId = getInstituteId();
    const { data, isLoading, isError, refetch } = useInstituteStorageUsage(instituteId);
    const header = (
        <PageHeader
            title="Storage and bandwidth"
            description="The files your institute stores with us, and how much your learners download or stream. Updated every night."
        />
    );

    if (isLoading) {
        return (
            <div className="flex flex-col gap-5">
                {header}
                <StatStripSkeleton count={2} />
                <Skeleton className="h-64 w-full" />
            </div>
        );
    }
    if (isError || !data) {
        return (
            <div className="flex flex-col gap-5">
                {header}
                <ErrorState
                    title="Storage and bandwidth did not load"
                    onRetry={() => void refetch()}
                />
            </div>
        );
    }

    const monthLabel = new Date(`${data.bandwidth_month}-01T00:00:00`).toLocaleDateString(locale, {
        month: 'long',
        year: 'numeric',
    });

    return (
        <div className="flex flex-col gap-5">
            {header}

            {!data.storage_as_of && !data.bandwidth_tracking_since && (
                <Alert>
                    <Info className="size-4" />
                    <AlertDescription>
                        Usage tracking has just started. The first numbers appear within two days.
                    </AlertDescription>
                </Alert>
            )}

            {data.allowance && (
                <AllowanceCard
                    current={data.allowance}
                    previous={data.allowance_previous_month}
                    previousCharge={data.previous_month_charge}
                    locale={locale}
                />
            )}

            <StatStrip columns={2}>
                <Stat
                    label="Storage used"
                    value={formatBytes(data.storage_bytes, locale)}
                    hint={[
                        `${data.storage_objects.toLocaleString(locale)} files`,
                        data.storage_as_of && `counted on ${dayText(data.storage_as_of, locale)}`,
                    ]
                        .filter(Boolean)
                        .join(', ')}
                />
                <Stat
                    label={`Bandwidth in ${monthLabel}`}
                    value={formatBytes(data.bandwidth_month_bytes, locale)}
                    hint={[
                        `${data.bandwidth_month_requests.toLocaleString(locale)} downloads and video plays`,
                        data.bandwidth_tracking_since &&
                            `measured since ${dayText(data.bandwidth_tracking_since, locale)}`,
                    ]
                        .filter(Boolean)
                        .join(', ')}
                />
            </StatStrip>

            <div className="grid gap-5 lg:grid-cols-2">
                <SectionCard title="What takes up the space">
                    <CategoryBreakdown
                        rows={data.storage_by_category}
                        total={data.storage_bytes}
                        locale={locale}
                        countLabel="files"
                    />
                </SectionCard>
                <SectionCard title="What learners download or stream">
                    <CategoryBreakdown
                        rows={data.bandwidth_month_by_category}
                        total={data.bandwidth_month_bytes}
                        locale={locale}
                        countLabel="requests"
                    />
                </SectionCard>
            </div>

            <SectionCard title="Daily bandwidth, last 30 days">
                {data.bandwidth_daily.length === 0 ? (
                    <p className="text-body text-neutral-600">Nothing measured yet.</p>
                ) : (
                    <div className="h-60">
                        <ResponsiveContainer width="100%" height="100%">
                            <BarChart
                                data={data.bandwidth_daily.map((d) => ({ ...d, gb: d.bytes / GB }))}
                                margin={chartMargin}
                            >
                                <CartesianGrid {...chartGrid} />
                                <XAxis
                                    {...chartAxis}
                                    dataKey="date"
                                    tickFormatter={(d: string) => dayText(d, locale)}
                                />
                                <YAxis
                                    {...chartAxis}
                                    tickFormatter={(v: number) =>
                                        `${v.toLocaleString(locale, { maximumFractionDigits: 1 })} GB`
                                    }
                                    width={64}
                                />
                                <Tooltip
                                    cursor={{ fill: CHART.hover }}
                                    content={
                                        <ChartTooltip
                                            names={{ gb: 'Used' }}
                                            format={(v) => formatBytes(Number(v) * GB, locale)}
                                            formatLabel={(d) => dayText(d, locale)}
                                        />
                                    }
                                />
                                <Bar
                                    dataKey="gb"
                                    fill={CHART.brand}
                                    maxBarSize={24}
                                    radius={[4, 4, 0, 0]}
                                />
                            </BarChart>
                        </ResponsiveContainer>
                    </div>
                )}
            </SectionCard>
        </div>
    );
}
