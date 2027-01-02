import { useMemo, useState, useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { useQueryClient } from '@tanstack/react-query';
import { Info, WarningCircle } from '@phosphor-icons/react';
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { Skeleton } from '@/components/ui/skeleton';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { MyButton } from '@/components/design-system/button';
import { MyDropdown } from '@/components/design-system/dropdown';
import { TopUpModal } from '@/components/common/ai-credits/TopUpModal';
import { formatEmailCredits } from '@/components/common/email-billing/EmailCostEstimate';
import { getInstituteId } from '@/constants/helper';
import {
    emailBillingKeys,
    recentBillingMonths,
    useEmailUsage,
    type EmailUsageSummary,
} from '@/services/email-billing-service';
import { EmailHeldBackList } from './EmailHeldBackList';
import { SectionCard } from '@/components/design-system/section-card';
import { PageHeader } from '@/components/design-system/page-header';
import { CHART, chartAxis, chartGrid, chartMargin, ChartTooltip } from '@/components/design-system/charts/chart-kit';
import { ErrorState } from '@/components/design-system/empty-state';
import { Meter } from '@/components/design-system/meter';
import { Stat, StatStrip, StatStripSkeleton } from '@/components/design-system/stat-strip';
import { formatDate } from '@/lib/formatters';

function monthLabel(month: string, locale: string): string {
    return new Date(`${month}-01T00:00:00`).toLocaleDateString(locale, {
        month: 'long',
        year: 'numeric',
    });
}

const shortDay = (date: string, locale: string) =>
    formatDate(`${date}T00:00:00`, { year: undefined });

/** Provider events shown to the admin, in order, with plain names. */
const DELIVERY_ROWS: { key: string; label: string }[] = [
    { key: 'DELIVERY', label: 'Delivered' },
    { key: 'OPEN', label: 'Opened' },
    { key: 'CLICK', label: 'Clicked a link' },
    { key: 'BOUNCE', label: 'Bounced' },
    { key: 'COMPLAINT', label: 'Marked as spam' },
];

function StatRow({ label, value, hint }: { label: string; value: string; hint?: string }) {
    return (
        <div className="flex items-baseline justify-between gap-3 py-2 text-body">
            <span className="text-neutral-600">{label}</span>
            <span className="text-end font-semibold tabular-nums text-neutral-900">
                {value}
                {hint && <span className="ms-1.5 font-normal text-neutral-500">{hint}</span>}
            </span>
        </div>
    );
}

function DeliveryCard({ delivery, locale }: { delivery: Record<string, number>; locale: string }) {
    const sent = delivery.SEND ?? 0;
    const anything = DELIVERY_ROWS.some((row) => (delivery[row.key] ?? 0) > 0) || sent > 0;
    return (
        <SectionCard
            title="How your emails did"
            description={
                sent > 0
                    ? `Out of ${sent.toLocaleString(locale)} emails handed to the mail provider.`
                    : undefined
            }
        >
            {!anything ? (
                <p className="text-body text-neutral-600">No delivery reports yet.</p>
            ) : (
                <div className="-my-2 divide-y divide-neutral-100">
                    {DELIVERY_ROWS.map((row) => {
                        const count = delivery[row.key] ?? 0;
                        const rate =
                            sent > 0
                                ? `${((count / sent) * 100).toLocaleString(locale, { maximumFractionDigits: 1 })}%`
                                : undefined;
                        return (
                            <StatRow
                                key={row.key}
                                label={row.label}
                                value={count.toLocaleString(locale)}
                                hint={rate}
                            />
                        );
                    })}
                </div>
            )}
        </SectionCard>
    );
}

function SentByTypeCard({ data, locale }: { data: EmailUsageSummary; locale: string }) {
    const emails = (cls: 'FREE' | 'ESSENTIAL' | 'BILLABLE') =>
        (data.byClass[cls]?.emails ?? 0).toLocaleString(locale);
    return (
        <SectionCard title="What was sent">
            <div className="-my-2 divide-y divide-neutral-100">
                <StatRow
                    label="Login codes, password resets and login details"
                    value={emails('FREE')}
                    hint="always free"
                />
                <StatRow label="Receipts and invoices" value={emails('ESSENTIAL')} />
                <StatRow label="All other emails" value={emails('BILLABLE')} />
            </div>
        </SectionCard>
    );
}

/**
 * Settings → Email usage: this month's free emails, the credits email has used, the wallet balance,
 * daily volume, how the emails did, and the emails held back for lack of credits.
 */
export default function EmailUsageSettings() {
    const { i18n } = useTranslation();
    const locale = i18n.language || 'en';
    const instituteId = getInstituteId();
    // Undefined = the server's current billing month; the server's answer anchors the picker, so
    // the browser's clock and timezone never decide which month is "this month".
    const [month, setMonth] = useState<string | undefined>(undefined);
    const [serverMonth, setServerMonth] = useState<string | undefined>(undefined);
    const queryClient = useQueryClient();
    const [topUpOpen, setTopUpOpen] = useState(false);
    const { data, isLoading, isError, refetch } = useEmailUsage(instituteId, month);
    useEffect(() => {
        if (month === undefined && data?.month) setServerMonth(data.month);
    }, [month, data?.month]);

    const months = useMemo(() => (serverMonth ? recentBillingMonths(serverMonth, 12) : []), [serverMonth]);
    const monthOptions = useMemo(
        () => months.map((m) => ({ value: m, label: monthLabel(m, locale) })),
        [months, locale]
    );
    const shownMonth = month ?? data?.month ?? serverMonth;
    const isCurrentMonth = month === undefined || month === serverMonth;

    const header = (
        <PageHeader
            title="Email usage"
            description="How many emails your institute sent, and what they cost."
            actions={
                <MyDropdown
                    currentValue={shownMonth ? monthLabel(shownMonth, locale) : ''}
                    dropdownList={monthOptions.map((o) => o.label)}
                    handleChange={(label) => {
                        const picked = monthOptions.find((o) => o.label === label);
                        if (picked) setMonth(picked.value);
                    }}
                    className="sm:w-48"
                    contentClassName="max-h-72 overflow-y-auto"
                />
            }
        />
    );

    if (isLoading) {
        return (
            <div className="flex flex-col gap-6">
                {header}
                <StatStripSkeleton count={3} />
                <Skeleton className="h-64 w-full" />
            </div>
        );
    }
    if (isError || !data || !instituteId) {
        return (
            <div className="flex flex-col gap-6">
                {header}
                <ErrorState title="Email usage did not load" onRetry={() => void refetch()} />
            </div>
        );
    }

    const free = data.freeUnitsPerMonth;
    const creditsUsed = data.chargedCredits + data.pendingCredits;
    const emailsPerCredit = data.creditsPerUnit > 0 ? Math.round(1 / data.creditsPerUnit) : null;
    const paused =
        !data.exempt &&
        data.enforced &&
        data.availableCredits !== null &&
        data.availableCredits <= 0 &&
        data.freeUnitsRemaining === 0;

    return (
        <div className="flex flex-col gap-5">
            {header}

            {data.exempt ? (
                <Alert>
                    <Info className="size-4" />
                    <AlertDescription>Emails are not charged for this institute.</AlertDescription>
                </Alert>
            ) : (
                paused && (
                    <Alert variant="destructive" className="border-danger-200 bg-danger-50">
                        <WarningCircle className="size-4" weight="fill" />
                        <AlertTitle className="text-danger-700">Emails are paused</AlertTitle>
                        <AlertDescription className="flex flex-col gap-3 text-danger-700 sm:flex-row sm:items-center sm:justify-between">
                            <span>
                                Emails are paused: no free emails or credits left. Add credits to
                                restart them.
                            </span>
                            <MyButton
                                type="button"
                                buttonType="primary"
                                scale="medium"
                                className="shrink-0"
                                onClick={() => setTopUpOpen(true)}
                            >
                                Add credits
                            </MyButton>
                        </AlertDescription>
                    </Alert>
                )
            )}

            <StatStrip columns={3}>
                <Stat
                    label="Free emails used"
                    value={
                        <>
                            {data.freeUnitsUsed.toLocaleString(locale)}
                            <span className="text-body font-normal text-neutral-500">
                                {' '}
                                of {free.toLocaleString(locale)}
                            </span>
                        </>
                    }
                    hint={`${data.freeUnitsRemaining.toLocaleString(locale)} left in ${monthLabel(data.month, locale)}`}
                >
                    <Meter
                        value={data.freeUnitsUsed}
                        max={free}
                        tone={data.freeUnitsRemaining === 0 ? 'warning' : 'brand'}
                        className="mt-2"
                    />
                </Stat>
                <Stat
                    label="Credits used for email"
                    value={formatEmailCredits(creditsUsed)}
                    hint={[
                        `${formatEmailCredits(data.chargedCredits)} charged`,
                        data.pendingCredits > 0 &&
                            `${formatEmailCredits(data.pendingCredits)} to be charged within the hour`,
                        data.unitsBeyondFree > 0 &&
                            `${data.unitsBeyondFree.toLocaleString(locale)} emails beyond the free ${free.toLocaleString(locale)}`,
                    ]
                        .filter(Boolean)
                        .join(', ')}
                />
                <Stat
                    label="Wallet balance"
                    value={
                        data.balance === null ? (
                            '—'
                        ) : (
                            <>
                                {formatEmailCredits(data.balance)}
                                <span className="text-body font-normal text-neutral-500">
                                    {' '}
                                    credits
                                </span>
                            </>
                        )
                    }
                    hint={
                        isCurrentMonth
                            ? data.balance === null
                                ? 'Balance could not be loaded right now.'
                                : 'The same credits pay for AI features.'
                            : 'Shown for the current month only.'
                    }
                />
            </StatStrip>

            {!data.exempt && (
                <p className="max-w-3xl text-body text-neutral-600">
                    The first {free.toLocaleString(locale)} emails each month are free. After that,{' '}
                    {emailsPerCredit ?? 25} emails cost 1 credit. Login codes, password resets and
                    login details are always free.
                </p>
            )}

            <SectionCard title="Emails per day">
                {data.daily.length === 0 ? (
                    <p className="text-body text-neutral-600">
                        No emails sent in {monthLabel(data.month, locale)}.
                    </p>
                ) : (
                    <div className="h-60">
                        <ResponsiveContainer width="100%" height="100%">
                            <BarChart data={data.daily} margin={chartMargin}>
                                <CartesianGrid {...chartGrid} />
                                <XAxis
                                    {...chartAxis}
                                    dataKey="date"
                                    tickFormatter={(d: string) => shortDay(d, locale)}
                                />
                                <YAxis {...chartAxis} allowDecimals={false} width={48} />
                                <Tooltip
                                    cursor={{ fill: CHART.hover }}
                                    content={
                                        <ChartTooltip
                                            names={{ emails: 'Sent' }}
                                            format={(v) => Number(v).toLocaleString(locale)}
                                            formatLabel={(d) => shortDay(d, locale)}
                                        />
                                    }
                                />
                                <Bar
                                    dataKey="emails"
                                    fill={CHART.brand}
                                    maxBarSize={24}
                                    radius={[4, 4, 0, 0]}
                                />
                            </BarChart>
                        </ResponsiveContainer>
                    </div>
                )}
            </SectionCard>

            <div className="grid gap-5 lg:grid-cols-2">
                <SentByTypeCard data={data} locale={locale} />
                <DeliveryCard delivery={data.delivery} locale={locale} />
            </div>

            {!data.exempt && <EmailHeldBackList instituteId={instituteId} />}

            <TopUpModal
                open={topUpOpen}
                onOpenChange={(open) => {
                    setTopUpOpen(open);
                    // A top-up lifts the pause; show the new balance straight away.
                    if (!open)
                        void queryClient.invalidateQueries({ queryKey: emailBillingKeys.all });
                }}
            />
        </div>
    );
}
