import { useNavigate } from '@tanstack/react-router';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { Skeleton } from '@/components/ui/skeleton';
import { fetchPaymentLogs } from '@/services/payment-logs';
import type { PaymentLogEntry } from '@/types/payment-logs';
import { formatMoney, resolveEntryCurrency } from '@/utils/payment-currency';
import { CardLink } from '@/components/design-system/card-link';
import { EmptyState } from '@/components/design-system/empty-state';
import { Initials } from '@/components/design-system/initials';
import { SectionCard } from '@/components/design-system/section-card';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import { formatDate, formatDateTime } from '@/lib/formatters';

interface RecentTransactionsWidgetProps {
    instituteId: string;
}

/**
 * Each row is shown in the currency it was actually charged in — this list mixes institutes and
 * plans, so a hardcoded ₹ printed genuine USD/AUD/GBP charges as rupees. See
 * `resolveEntryCurrency` for why `payment_log.currency` alone isn't enough.
 */
const formatAmount = (entry: PaymentLogEntry): string => {
    const amount = entry.payment_log?.payment_amount;
    if (!amount && amount !== 0) return '—';
    return formatMoney(amount, resolveEntryCurrency(entry), { maximumFractionDigits: 0 });
};

/**
 * `created_at` is a UTC instant, so it is shown in the viewer's own zone — the same
 * local clock the Manage Payments table shows. `hasTime` is false only for the `date` fallback,
 * which is a DATE column at UTC midnight: it has no real time, and must be pinned to UTC or it
 * renders as the previous day west of UTC.
 */
const paymentTime = (iso: string | null | undefined, hasTime: boolean): string => {
    if (!iso) return '';
    return hasTime
        ? formatDateTime(iso, { year: undefined })
        : formatDate(iso, { year: undefined, timeZone: 'UTC' });
};

const statusTone = (status: string | null | undefined): StatusTone => {
    const s = (status || '').toUpperCase();
    if (s === 'PAID') return 'success';
    if (s === 'PAYMENT_PENDING' || s === 'NOT_INITIATED' || s === 'PENDING') return 'warning';
    if (s === 'FAILED' || s === 'CANCELLED') return 'danger';
    return 'neutral';
};

const buildStatusLabel =
    (t: TFunction) =>
    (status: string | null | undefined): string => {
        const s = (status || '').toUpperCase();
        if (s === 'PAID') return t('status.success');
        if (s === 'PAYMENT_PENDING' || s === 'NOT_INITIATED') return t('status.pending');
        // A stale, unfinished checkout — neither pending nor failed. Neutral tone, plain label.
        if (s === 'ABANDONED') return 'Abandoned';
        // Paid on the QR of a closed checkout and refunded by the gateway.
        if (s === 'GATEWAY_REFUNDED') return 'Auto-refunded';
        // A failed attempt paid on a later retry — neutral, it needs nothing.
        if (s === 'RETRIED') return 'Retried';
        if (s === 'FAILED') return t('status.failed');
        if (s === 'CANCELLED') return t('status.cancelled');
        return status || '—';
    };

export default function RecentTransactionsWidget({ instituteId }: RecentTransactionsWidgetProps) {
    const navigate = useNavigate();
    const { t } = useTranslation('dashboardRecentTransactionsWidget');
    const statusLabel = buildStatusLabel(t);
    const { data, isLoading, isError } = useQuery({
        queryKey: ['DASHBOARD_RECENT_PAYMENTS', instituteId],
        // One row per payment: a package payment or a multi-course checkout is not repeated per course.
        queryFn: () => fetchPaymentLogs(0, 5, { group_payments: true }),
        staleTime: 60_000,
        retry: false,
        enabled: !!instituteId,
    });

    if (isError) return null;

    const rows = data?.content || [];

    return (
        <SectionCard
            title={t('heading')}
            description={t('description')}
            actions={<CardLink href="/manage-payments">{t('viewAll')}</CardLink>}
            className="h-full"
        >
            {isLoading ? (
                <ul className="flex flex-col gap-1">
                    {[0, 1, 2, 3, 4].map((i) => (
                        <li key={i} className="flex items-center gap-3 py-2">
                            <Skeleton className="size-9 rounded-full" />
                            <div className="flex flex-1 flex-col gap-1.5">
                                <Skeleton className="h-3.5 w-2/3" />
                                <Skeleton className="h-3 w-1/3" />
                            </div>
                            <Skeleton className="h-3.5 w-14" />
                        </li>
                    ))}
                </ul>
            ) : rows.length === 0 ? (
                <EmptyState compact title={t('emptyState')} />
            ) : (
                <ul className="-my-2 flex flex-col">
                    {rows.map((entry) => {
                        const log = entry.payment_log;
                        const user = entry.user;
                        const status = entry.current_payment_status || log.payment_status;
                        const fullName =
                            user?.full_name || user?.username || t('fallback.unknownUser');
                        const vendor = (log.vendor || t('fallback.manualVendor')).replace(
                            /_/g,
                            ' '
                        );
                        // created_at is a real instant and carries the payment's clock time; `date`
                        // is a DATE column (UTC midnight) with no usable time.
                        const when = log.created_at
                            ? paymentTime(log.created_at, true)
                            : paymentTime(log.date, false);
                        return (
                            <li key={log.id}>
                                <button
                                    type="button"
                                    onClick={() => navigate({ to: '/manage-payments' })}
                                    className="-mx-2 flex w-full min-w-full items-center gap-3 rounded-md p-2 text-start transition-colors hover:bg-neutral-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                                >
                                    <Initials name={fullName} />
                                    <span className="flex min-w-0 flex-1 flex-col">
                                        <span className="truncate text-body font-medium text-neutral-900">
                                            {fullName}
                                        </span>
                                        <span className="truncate text-caption text-neutral-500">
                                            {[vendor, when].filter(Boolean).join(' · ')}
                                        </span>
                                    </span>
                                    <span className="flex shrink-0 flex-col items-end gap-0.5">
                                        <span className="text-body font-semibold tabular-nums text-neutral-900">
                                            {formatAmount(entry)}
                                        </span>
                                        <StatusPill
                                            tone={statusTone(status)}
                                            className="px-1.5 py-0"
                                        >
                                            {statusLabel(status)}
                                        </StatusPill>
                                    </span>
                                </button>
                            </li>
                        );
                    })}
                </ul>
            )}
        </SectionCard>
    );
}
