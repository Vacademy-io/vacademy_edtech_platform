import { isInEvalezyShell } from '@/lib/evalezy-mode';
import { useState, useMemo, useEffect } from 'react';
import {
    creditHistoryText,
    isApiCharge,
    useAiCreditsQuery,
    useAiTransactionsQuery,
    useAiUsageAnalyticsQuery,
    useAiUsageForecastQuery,
    useUserAiUsageQuery,
} from '@/services/ai-credits/get-ai-credits';
import { getUserId } from '@/utils/userDetails';
import { parseUtcDate } from '@/utils/dateUtils';
import { isIOS } from '@/native';
import { toast } from 'sonner';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { TopUpModal } from './TopUpModal';
import { TOP_UP_EVENT, type TopUpRequestDetail } from './top-up-bridge';
import { UsageHistoryV2 } from './UsageHistoryV2';
import { UsageAnalyticsV2 } from './UsageAnalyticsV2';
import { PlanSummaryCard } from './PlanSummaryCard';
import {
    LowCreditPlansNudge,
    goToPlans,
    shouldNudgePlans,
    useStorefrontVisible,
} from './PlanEntryPoints';
import { BillingDocumentRow, sortDocuments } from './PlanBillingDocuments';
import { useBillingDocumentsQuery } from '@/services/ai-plans/storefront';
import { useTranslation } from 'react-i18next';
import { useUsageConfigQuery } from '@/services/ai-credits/usage-v2';
import {
    usePlatformInvoicesQuery,
    consumeTopUpReturnId,
    downloadInvoicePdf,
    type PlatformInvoiceSummary,
} from '@/services/ai-credits/credit-pack-services';
import type {
    CreditTransaction,
    UsageByRequestType,
    TopModel,
} from '@/services/ai-credits/get-ai-credits';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { Skeleton } from '@/components/ui/skeleton';
import { Separator } from '@/components/ui/separator';
import {
    ArrowDown,
    ArrowUp,
    Coins,
    Warning,
    CaretDown,
    DownloadSimple,
    FileText,
} from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { MyButton } from '@/components/design-system/button';
import { Segmented } from '@/components/design-system/segmented';
import { formatDate, formatDateTime } from '@/lib/formatters';

type TabId = 'overview' | 'transactions' | 'analytics' | 'billing';

// ─── Badge (Trigger) ───────────────────────────────
interface AiCreditsBadgeProps {
    currentBalance: string;
    isLowBalance: boolean;
    className?: string;
}

// Same 2 decimals the Overview's Total Balance uses: with 1 decimal a 0.05
// balance read "0.1" in the badge and header but "0.05" in the Overview.
function formatBalance(value: number): string {
    return (Number.isFinite(value) ? value : 0).toFixed(2);
}

function AiCreditsBadge({ currentBalance, isLowBalance, className }: AiCreditsBadgeProps) {
    const balance = parseFloat(currentBalance || '0');
    return (
        <div
            className={cn(
                'flex h-9 cursor-pointer items-center gap-1.5 rounded-md px-2.5 text-nav text-neutral-700 transition-colors',
                isLowBalance
                    ? 'bg-warning-50 text-warning-700 hover:bg-warning-100'
                    : 'hover:bg-neutral-200/60 hover:text-neutral-900',
                className
            )}
        >
            {isLowBalance ? (
                <Warning className="size-4" weight="fill" />
            ) : (
                <Coins className="size-4" />
            )}
            <span className="font-semibold tabular-nums">{formatBalance(balance)}</span>
            <span className="hidden xl:inline">AI credits</span>
            <CaretDown className="size-3" />
        </div>
    );
}

// ─── Transaction Type Config ─────────────────────────
const txTypeConfig: Record<string, { label: string; icon: typeof ArrowDown }> = {
    USAGE_DEDUCTION: { label: 'Usage', icon: ArrowDown },
    INITIAL_GRANT: { label: 'Grant', icon: ArrowUp },
    ADMIN_GRANT: { label: 'Admin Grant', icon: ArrowUp },
    REFUND: { label: 'Refund', icon: ArrowUp },
};

// ─── Overview Tab ──────────────────────────────────
export function OverviewTab({ storefrontVisible = false }: { storefrontVisible?: boolean }) {
    const { data: credits, isLoading: isCreditsLoading } = useAiCreditsQuery(true);
    const { data: forecast, isLoading: isForecastLoading } = useAiUsageForecastQuery(true);
    const { data: analytics, isLoading: isAnalyticsLoading } = useAiUsageAnalyticsQuery(7, true);
    const selfUserId = getUserId();
    const { data: selfUsage, isLoading: isSelfUsageLoading } = useUserAiUsageQuery(
        selfUserId,
        7,
        true
    );

    const usedCredits = parseFloat(credits?.used_credits || '0');
    const currentBalance = parseFloat(credits?.current_balance || '0');
    // In the Evalezy shell, used + left: a balance credited without a ledger entry leaves
    // total_credits behind ("757 / 100", "2808% consumed" on a healthy balance).
    const totalCredits = isInEvalezyShell()
        ? usedCredits + currentBalance
        : parseFloat(credits?.total_credits || '0');
    const usagePercent = totalCredits > 0 ? (usedCredits / totalCredits) * 100 : 0;
    const nudgePlans =
        storefrontVisible &&
        shouldNudgePlans(!!credits?.is_low_balance, forecast?.estimated_days_remaining);

    const getBarColor = () => {
        if (usagePercent > 80) return 'bg-danger-500';
        if (usagePercent > 60) return 'bg-warning-500';
        return 'bg-primary-500';
    };

    if (isCreditsLoading) {
        return (
            <div className="space-y-4 p-1">
                <Skeleton className="h-20 w-full rounded-xl" />
                <Skeleton className="h-16 w-full rounded-xl" />
                <Skeleton className="h-16 w-full rounded-xl" />
            </div>
        );
    }

    return (
        <div className="space-y-3">
            {/* Credit balance */}
            <div className="rounded-xl border border-neutral-200 bg-card p-4">
                <div className="text-caption text-neutral-600">Total balance</div>
                <div className="mb-3 mt-0.5 flex items-baseline gap-1.5">
                    <span className="text-h2 tabular-nums text-neutral-900">
                        {currentBalance.toFixed(2)}
                    </span>
                    <span className="text-caption tabular-nums text-neutral-500">
                        of {totalCredits.toFixed(0)} credits
                    </span>
                </div>
                <div className="mb-1.5 h-1.5 overflow-hidden rounded-full bg-neutral-200">
                    <div
                        className={cn(
                            'h-full rounded-full transition-all duration-500',
                            getBarColor()
                        )}
                        style={{ width: `${Math.min(usagePercent, 100)}%` }} // design-lint-ignore: data-driven width
                    />
                </div>
                <div className="flex justify-between text-caption tabular-nums text-neutral-500">
                    <span>{usedCredits.toFixed(1)} used</span>
                    <span>{usagePercent.toFixed(0)}%</span>
                </div>
            </div>

            {/* AI plan (renders nothing unless the institute has a plan in effect,
                or — storefront on — a small "Plans from …" card) */}
            <PlanSummaryCard storefrontAllowed={storefrontVisible} />

            <StatStrip columns={2}>
                <Stat
                    label="Days left"
                    value={forecast?.estimated_days_remaining ?? '—'}
                    loading={isForecastLoading}
                />
                <Stat
                    label="Used per day"
                    value={
                        forecast?.average_daily_usage != null
                            ? Number(forecast.average_daily_usage).toFixed(2)
                            : '—'
                    }
                    loading={isForecastLoading}
                />
                <Stat
                    label="Requests, 7 days"
                    value={analytics?.total_requests ?? '—'}
                    loading={isAnalyticsLoading}
                />
                <Stat
                    label="Credits used, 7 days"
                    value={
                        analytics?.total_credits_used != null
                            ? Number(analytics.total_credits_used).toFixed(1)
                            : '—'
                    }
                    loading={isAnalyticsLoading}
                />
                <Stat
                    className="col-span-2"
                    label="Used by you, 7 days"
                    value={`${(selfUsage?.total_credits ?? 0).toFixed(1)} credits`}
                    hint={`${selfUsage?.request_count ?? 0} requests`}
                    loading={isSelfUsageLoading}
                />
            </StatStrip>

            {/* Running low and plans are on offer: suggest a plan (replaces the tip) */}
            {nudgePlans && <LowCreditPlansNudge />}

            {/* Forecast recommendation */}
            {!nudgePlans && forecast?.recommendation && (
                <p className="px-1 text-caption text-neutral-600">{forecast.recommendation}</p>
            )}
        </div>
    );
}

// ─── Transactions Tab ──────────────────────────────
export function TransactionsTab() {
    const [page, setPage] = useState(1);
    const { data, isLoading } = useAiTransactionsQuery(page, 8, undefined, true);

    if (isLoading) {
        return (
            <div className="space-y-2">
                {[...Array(5)].map((_, i) => (
                    <Skeleton key={i} className="h-12 w-full rounded-lg" />
                ))}
            </div>
        );
    }

    const transactions = data?.transactions || [];

    if (transactions.length === 0) {
        return (
            <div className="flex flex-col items-center justify-center py-8 text-center text-body text-neutral-500">
                No transactions yet
            </div>
        );
    }

    return (
        <div>
            {transactions.map((tx: CreditTransaction) => {
                const cfg = txTypeConfig[tx.transaction_type] ?? {
                    label: 'Transaction',
                    icon: ArrowDown,
                };
                const Icon = cfg.icon;
                const isPositive = tx.amount > 0;
                return (
                    <div
                        key={tx.id}
                        className="flex items-start gap-2.5 border-b border-neutral-200 px-1 py-2.5 last:border-b-0"
                    >
                        <Icon className="mt-0.5 size-4 shrink-0 text-neutral-500" />
                        <div className="min-w-0 flex-1">
                            <div className="flex items-center gap-1.5">
                                {/* A copy check row names the copy: all of it has to stay readable. */}
                                <span
                                    className={cn(
                                        'text-body font-medium text-neutral-900',
                                        tx.request_type === 'evaluation'
                                            ? 'min-w-0 break-words'
                                            : 'truncate'
                                    )}
                                >
                                    {creditHistoryText(tx.description) || cfg.label}
                                </span>
                                {isApiCharge(tx.description) && (
                                    <span
                                        title="Sent and checked through the API"
                                        className="shrink-0 rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700"
                                    >
                                        API
                                    </span>
                                )}
                            </div>
                            <div className="mt-0.5 flex items-center gap-2 text-caption text-neutral-500">
                                {tx.model_name && (
                                    <span className="truncate">
                                        {tx.model_name.split('/').pop()}
                                    </span>
                                )}
                                <span>
                                    {formatDateTime(parseUtcDate(tx.created_at), {
                                        year: undefined,
                                    })}
                                </span>
                            </div>
                        </div>
                        <div className="text-end tabular-nums">
                            <span
                                className={cn(
                                    'text-body font-semibold',
                                    isPositive ? 'text-success-600' : 'text-neutral-900'
                                )}
                            >
                                {isPositive ? '+' : ''}
                                {Number(tx.amount).toFixed(2)}
                            </span>
                            <div className="text-caption text-neutral-500">
                                Balance {Number(tx.balance_after).toFixed(1)}
                            </div>
                        </div>
                    </div>
                );
            })}
            {/* Pagination */}
            {data && data.total_pages > 1 && (
                <div className="flex items-center justify-center gap-3 pt-2">
                    <MyButton
                        buttonType="secondary"
                        scale="small"
                        onClick={() => setPage((p) => Math.max(1, p - 1))}
                        disable={page <= 1}
                    >
                        Previous
                    </MyButton>
                    <span className="text-caption tabular-nums text-neutral-600">
                        {page} of {data.total_pages}
                    </span>
                    <MyButton
                        buttonType="secondary"
                        scale="small"
                        onClick={() => setPage((p) => Math.min(data.total_pages, p + 1))}
                        disable={page >= data.total_pages}
                    >
                        Next
                    </MyButton>
                </div>
            )}
        </div>
    );
}

// ─── Analytics Tab ─────────────────────────────────
export function AnalyticsTab() {
    const [days, setDays] = useState(30);
    const { data: analytics, isLoading } = useAiUsageAnalyticsQuery(days, true);

    if (isLoading) {
        return (
            <div className="space-y-3">
                <Skeleton className="h-16 w-full rounded-lg" />
                <Skeleton className="h-16 w-full rounded-lg" />
                <Skeleton className="h-24 w-full rounded-lg" />
            </div>
        );
    }

    if (!analytics) {
        return (
            <div className="flex flex-col items-center justify-center py-8 text-center text-body text-neutral-500">
                No usage to show yet
            </div>
        );
    }

    return (
        <div className="space-y-3">
            {/* Period selector */}
            <Segmented
                size="small"
                value={days}
                onChange={setDays}
                options={[7, 14, 30].map((d) => ({ value: d, label: `${d} days` }))}
            />

            {/* Usage by type */}
            {analytics.by_request_type && analytics.by_request_type.length > 0 && (
                <div className="rounded-xl border border-neutral-200 bg-card p-4">
                    <h4 className="mb-2 text-body font-semibold text-neutral-900">Usage by type</h4>
                    <div className="space-y-2">
                        {analytics.by_request_type.map((item: UsageByRequestType) => (
                            <div key={item.request_type}>
                                <div className="flex items-center justify-between">
                                    <span className="text-body capitalize text-neutral-800">
                                        {item.request_type}
                                    </span>
                                    <span className="text-caption tabular-nums text-neutral-600">
                                        {Number(item.total_credits).toFixed(1)} credits
                                    </span>
                                </div>
                                <div className="mt-1 h-1.5 overflow-hidden rounded-full bg-neutral-200">
                                    <div
                                        className="h-full rounded-full bg-primary-500 transition-all duration-500"
                                        style={{ width: `${item.percentage}%` }}
                                    />
                                </div>
                                <div className="mt-0.5 flex justify-between text-caption tabular-nums text-neutral-500">
                                    <span>{item.total_requests} requests</span>
                                    <span>{Number(item.percentage).toFixed(1)}%</span>
                                </div>
                            </div>
                        ))}
                    </div>
                </div>
            )}

            {/* Top models */}
            {analytics.top_models && analytics.top_models.length > 0 && (
                <div className="rounded-xl border border-neutral-200 bg-card p-4">
                    <h4 className="mb-2 text-body font-semibold text-neutral-900">
                        Most used models
                    </h4>
                    <div className="space-y-1.5">
                        {analytics.top_models.slice(0, 5).map((model: TopModel, i: number) => (
                            <div key={model.model} className="flex items-center gap-2 py-0.5">
                                <span className="w-4 text-caption tabular-nums text-neutral-500">
                                    {i + 1}
                                </span>
                                <div className="min-w-0 flex-1">
                                    <span className="block truncate text-body text-neutral-800">
                                        {model.model.split('/').pop()}
                                    </span>
                                </div>
                                <div className="text-end text-caption tabular-nums text-neutral-500">
                                    <span className="font-semibold text-neutral-700">
                                        {Number(model.credits).toFixed(1)}
                                    </span>{' '}
                                    · {model.requests}
                                </div>
                            </div>
                        ))}
                    </div>
                </div>
            )}

            {/* Daily usage mini chart */}
            {analytics.by_day && analytics.by_day.length > 0 && (
                <div className="rounded-xl border border-neutral-200 bg-card p-4">
                    <h4 className="mb-2 text-body font-semibold text-neutral-900">Usage per day</h4>
                    <DailyUsageChart data={analytics.by_day} />
                </div>
            )}
        </div>
    );
}

// ─── Mini Bar Chart ────────────────────────────────
function DailyUsageChart({ data }: { data: { date: string; total_credits: number }[] }) {
    const maxCredits = useMemo(
        () => Math.max(...data.map((d) => Number(d.total_credits)), 0.1),
        [data]
    );
    const last7 = data.slice(-7);

    return (
        <div className="flex items-end gap-1" style={{ height: 48 }}>
            {last7.map((day) => {
                const h = Math.max((Number(day.total_credits) / maxCredits) * 100, 4);
                return (
                    <div
                        key={day.date}
                        className="group relative flex flex-1 flex-col items-center"
                    >
                        <div
                            className="w-full rounded-t bg-primary-300 transition-colors group-hover:bg-primary-500"
                            style={{ height: `${h}%` }}
                        />
                        <span className="mt-1 text-2xs text-neutral-500">
                            {formatDate(day.date, {
                                weekday: 'narrow',
                                day: undefined,
                                month: undefined,
                                year: undefined,
                                timeZone: 'UTC',
                            })}
                        </span>
                        {/* Tooltip */}
                        <div className="pointer-events-none absolute -top-8 left-1/2 -translate-x-1/2 scale-0 rounded bg-neutral-900 px-1.5 py-0.5 text-2xs text-white shadow-lg transition-transform group-hover:scale-100">
                            {Number(day.total_credits).toFixed(2)}
                        </div>
                    </div>
                );
            })}
        </div>
    );
}

// ─── Billing Tab ───────────────────────────────────
// Credit-pack invoices exactly as before; with the plan storefront on, AI plan
// invoices and every credit note (from the plans facade) are listed below them.
export function BillingTab({ storefrontVisible = false }: { storefrontVisible?: boolean }) {
    return (
        <div className="space-y-3">
            <PackInvoiceList />
            {storefrontVisible && <PlanDocumentList />}
        </div>
    );
}

function PlanDocumentList() {
    const { t } = useTranslation('aiPlans');
    const instituteId = getCurrentInstituteId();
    const { data } = useBillingDocumentsQuery(instituteId);
    const docs = sortDocuments(
        (data ?? []).filter((d) => d.doc_type === 'CREDIT_NOTE' || d.item_kind !== 'CREDIT_PACK')
    );
    if (!instituteId || docs.length === 0) return null;
    return (
        <div className="space-y-1.5">
            <p className="text-caption font-medium text-neutral-600">
                {t('invoices.popoverTitle')}
            </p>
            <ul className="space-y-1.5">
                {docs.map((d) => (
                    <BillingDocumentRow
                        key={`${d.doc_type}-${d.id}`}
                        instituteId={instituteId}
                        doc={d}
                        compact
                    />
                ))}
            </ul>
        </div>
    );
}

// AI credit purchase invoices (credit packs).
function PackInvoiceList() {
    const instituteId = getCurrentInstituteId();
    const { data, isLoading, isError } = usePlatformInvoicesQuery(instituteId);
    const [downloadingId, setDownloadingId] = useState<string | null>(null);

    const handleDownload = async (inv: PlatformInvoiceSummary) => {
        setDownloadingId(inv.invoice_id);
        try {
            await downloadInvoicePdf(inv.invoice_id, `${inv.invoice_number}.pdf`);
        } catch {
            toast.error('Could not download the invoice', {
                description: 'Please try again in a moment.',
            });
        } finally {
            setDownloadingId(null);
        }
    };

    if (isLoading) {
        return (
            <div className="space-y-2">
                {[...Array(4)].map((_, i) => (
                    <Skeleton key={i} className="h-14 w-full rounded-lg" />
                ))}
            </div>
        );
    }

    if (isError) {
        return (
            <div className="rounded-lg border border-danger-200 bg-danger-50 px-3 py-2 text-body text-danger-700">
                Could not load invoices. Please try again later.
            </div>
        );
    }

    const invoices = data ?? [];

    if (invoices.length === 0) {
        return (
            <div className="flex flex-col items-center justify-center py-8 text-center text-body text-neutral-500">
                No purchases yet
                <span className="mt-1 text-caption text-neutral-500">
                    GST tax invoices for credit top-ups will appear here.
                </span>
            </div>
        );
    }

    return (
        <div className="space-y-1.5">
            {invoices.map((inv) => {
                const refunded = inv.payment_status !== 'PAID';
                const busy = downloadingId === inv.invoice_id;
                return (
                    <div
                        key={inv.invoice_id}
                        className="flex items-start gap-2.5 border-b border-neutral-200 px-1 py-2.5 last:border-b-0"
                    >
                        <FileText className="mt-0.5 size-4 shrink-0 text-neutral-500" />
                        <div className="min-w-0 flex-1">
                            <div className="flex items-center gap-1.5">
                                <span className="truncate text-body font-medium text-neutral-900">
                                    {inv.pack_name} · {Number(inv.credits).toLocaleString('en-IN')}{' '}
                                    credits
                                </span>
                                {refunded && (
                                    <span className="rounded-full bg-warning-50 px-2 py-0.5 text-caption font-medium text-warning-700">
                                        {inv.payment_status === 'REFUNDED'
                                            ? 'Refunded'
                                            : 'Partly refunded'}
                                    </span>
                                )}
                            </div>
                            <div className="mt-0.5 flex items-center gap-2 text-caption text-neutral-500">
                                <span className="truncate">{inv.invoice_number}</span>
                                <span>{formatDate(parseUtcDate(inv.issued_at))}</span>
                                {inv.buyer_gstin && (
                                    <span className="rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700">
                                        B2B
                                    </span>
                                )}
                            </div>
                        </div>
                        <div className="text-end">
                            <div className="text-body font-semibold tabular-nums text-neutral-900">
                                {inv.display_total_major}
                            </div>
                            <div className="text-caption text-neutral-500">
                                {inv.is_export
                                    ? 'GST 0% (export)'
                                    : `incl. GST ${(inv.tax_amount_minor / 100).toLocaleString(
                                          'en-IN',
                                          {
                                              minimumFractionDigits: 2,
                                              maximumFractionDigits: 2,
                                          }
                                      )}`}
                            </div>
                        </div>
                        <button
                            type="button"
                            onClick={() => handleDownload(inv)}
                            disabled={busy}
                            title="Download GST tax invoice (PDF)"
                            aria-label={`Download invoice ${inv.invoice_number}`}
                            className="ms-1 rounded-md border border-neutral-200 p-1.5 text-neutral-600 transition-colors hover:bg-accent hover:text-neutral-900 disabled:opacity-50"
                        >
                            <DownloadSimple
                                className={cn('size-3.5', busy && 'animate-pulse')}
                                weight="bold"
                            />
                        </button>
                    </div>
                );
            })}
        </div>
    );
}

// ─── Tab buttons ───────────────────────────────────
const tabs: { id: TabId; label: string }[] = [
    { id: 'overview', label: 'Overview' },
    { id: 'transactions', label: 'History' },
    { id: 'analytics', label: 'Analytics' },
    { id: 'billing', label: 'Billing' },
];

// ─── Main Component ────────────────────────────────
interface AiCreditsPanelProps {
    className?: string;
    /** Override the default badge trigger. Must be a single focusable element (e.g. a button). */
    trigger?: React.ReactNode;
    popoverSide?: 'top' | 'right' | 'bottom' | 'left';
    popoverAlign?: 'start' | 'center' | 'end';
    popoverSideOffset?: number;
    /** Override the default "Explore AI Tools" link in the footer. Pass `null` to hide it. */
    footerAction?: React.ReactNode | null;
    /** When true, hide the Top Up button and modal (e.g. for non-admin Vimotion users). */
    hideTopUp?: boolean;
}

export function AiCreditsPanel({
    className,
    trigger,
    popoverSide,
    popoverAlign = 'end',
    popoverSideOffset = 8,
    footerAction,
    hideTopUp: hideTopUpProp = false,
}: AiCreditsPanelProps) {
    // Apple Guideline 3.1.1: digital credit purchases are not allowed outside of
    // In-App Purchase, so we hide the Top Up entry points entirely on native iOS.
    const hideTopUp = hideTopUpProp || isIOS();
    const { data: credits, isError } = useAiCreditsQuery(true);
    const [activeTab, setActiveTab] = useState<TabId>('overview');
    const [isOpen, setIsOpen] = useState(false);
    const [topUpOpen, setTopUpOpen] = useState(false);
    const [resumePaymentId, setResumePaymentId] = useState<string | null>(null);

    // Usage metering v2 (History v2 / Analytics v2). Asked for only once the
    // popover is opened; any error or a false flag keeps today's v1 tabs.
    const instituteId = getCurrentInstituteId();
    const usageConfig = useUsageConfigQuery(instituteId, isOpen);
    // AI plan storefront: asked for only once the popover is open; admin-only,
    // off by default, hidden on iOS — null keeps the popover exactly as before.
    const storefront = useStorefrontVisible(instituteId, isOpen && !hideTopUp);
    const storefrontVisible = !!storefront;
    const { t: tPlans } = useTranslation('aiPlans');
    const usageV2 =
        !!instituteId && usageConfig.data?.history_v2_enabled === true ? instituteId : null;
    const usageV2Admin = usageConfig.data?.is_admin === true;
    // Hold the History/Analytics tabs on a skeleton while the flag is in
    // flight so v1 and v2 never both fire their requests.
    const usageConfigPending = isOpen && !!instituteId && usageConfig.isPending;

    // Returning from Razorpay's hosted payment: reopen the top-up modal straight
    // into its polling/confirmation state.
    useEffect(() => {
        const pp = consumeTopUpReturnId();
        if (!pp) return;
        setResumePaymentId(pp);
        setTopUpOpen(true);
    }, []);

    // Other parts of the portal (the assistant panel) can ask for the top-up window.
    useEffect(() => {
        if (hideTopUp) return;
        const open = (event: Event) => {
            (event as CustomEvent<TopUpRequestDetail>).detail.handled = true;
            setTopUpOpen(true);
        };
        window.addEventListener(TOP_UP_EVENT, open);
        return () => window.removeEventListener(TOP_UP_EVENT, open);
    }, [hideTopUp]);

    if (!credits || isError) return null;

    return (
        <Popover open={isOpen} onOpenChange={setIsOpen}>
            <PopoverTrigger asChild>
                {trigger ?? (
                    <button className={cn('cursor-pointer outline-none', className)}>
                        <AiCreditsBadge
                            currentBalance={credits.current_balance}
                            isLowBalance={credits.is_low_balance}
                        />
                    </button>
                )}
            </PopoverTrigger>
            <PopoverContent
                side={popoverSide}
                align={popoverAlign}
                sideOffset={popoverSideOffset}
                className="w-80 overflow-hidden p-0 shadow-lg sm:w-96"
            >
                {/* Header */}
                <div className="flex items-baseline justify-between px-4 pb-2 pt-4">
                    <h3 className="text-title text-neutral-900">AI credits</h3>
                    <span className="text-caption text-neutral-600">
                        <span className="text-body font-semibold tabular-nums text-neutral-900">
                            {formatBalance(parseFloat(credits.current_balance || '0'))}
                        </span>{' '}
                        left
                    </span>
                </div>

                {/* Tab bar */}
                <div className="flex gap-5 border-b border-neutral-200 px-4">
                    {tabs.map((tab) => {
                        // Billing (purchase invoices) only makes sense where top-ups do.
                        if (tab.id === 'billing' && hideTopUp) return null;
                        return (
                            <button
                                key={tab.id}
                                onClick={() => setActiveTab(tab.id)}
                                className={cn(
                                    '-mb-px border-b-2 py-2 text-nav transition-colors',
                                    activeTab === tab.id
                                        ? 'border-primary-500 font-semibold text-neutral-900'
                                        : 'border-transparent text-neutral-600 hover:text-neutral-900'
                                )}
                            >
                                {tab.label}
                            </button>
                        );
                    })}
                </div>

                {/* Content */}
                <div className="max-h-96 overflow-y-auto">
                    <div className="p-4">
                        {activeTab === 'overview' && (
                            <OverviewTab storefrontVisible={storefrontVisible} />
                        )}
                        {(activeTab === 'transactions' || activeTab === 'analytics') &&
                        usageConfigPending ? (
                            <div className="space-y-2">
                                {[...Array(4)].map((_, i) => (
                                    <Skeleton key={i} className="h-12 w-full rounded-lg" />
                                ))}
                            </div>
                        ) : (
                            <>
                                {activeTab === 'transactions' &&
                                    (usageV2 ? (
                                        <UsageHistoryV2
                                            instituteId={usageV2}
                                            isAdmin={usageV2Admin}
                                        />
                                    ) : (
                                        <TransactionsTab />
                                    ))}
                                {activeTab === 'analytics' &&
                                    (usageV2 ? (
                                        <UsageAnalyticsV2
                                            instituteId={usageV2}
                                            isAdmin={usageV2Admin}
                                        />
                                    ) : (
                                        <AnalyticsTab />
                                    ))}
                            </>
                        )}
                        {activeTab === 'billing' && (
                            <BillingTab storefrontVisible={storefrontVisible} />
                        )}
                    </div>
                </div>

                {/* Footer */}
                <Separator />
                <div className="flex items-center justify-between px-4 py-2.5">
                    {footerAction === null || hideTopUp ? (
                        <span />
                    ) : (
                        footerAction ?? (
                            <div className="flex items-center gap-1.5">
                                <MyButton
                                    type="button"
                                    scale="small"
                                    onClick={() => {
                                        setIsOpen(false);
                                        setTopUpOpen(true);
                                    }}
                                >
                                    Top up
                                </MyButton>
                                {storefrontVisible && (
                                    <MyButton
                                        type="button"
                                        buttonType="secondary"
                                        scale="small"
                                        onClick={() => {
                                            setIsOpen(false);
                                            goToPlans();
                                        }}
                                    >
                                        {tPlans('entry.plansLink')}
                                    </MyButton>
                                )}
                            </div>
                        )
                    )}

                    {credits.is_low_balance ? (
                        <span className="flex items-center gap-1 text-caption font-medium text-warning-700">
                            <Warning className="size-3.5" weight="fill" />
                            Low balance
                        </span>
                    ) : (
                        <span className="text-caption text-neutral-500">
                            Updated{' '}
                            {credits.updated_at
                                ? formatDateTime(parseUtcDate(credits.updated_at), {
                                      year: undefined,
                                  })
                                : 'recently'}
                        </span>
                    )}
                </div>
            </PopoverContent>
            {!hideTopUp && (
                <TopUpModal
                    open={topUpOpen}
                    onOpenChange={(o) => {
                        setTopUpOpen(o);
                        if (!o) setResumePaymentId(null);
                    }}
                    resumePaymentId={resumePaymentId}
                />
            )}
        </Popover>
    );
}
