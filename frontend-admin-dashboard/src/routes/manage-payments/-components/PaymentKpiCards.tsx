import { cn } from '@/lib/utils';
import { Meter } from '@/components/design-system/meter';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { formatMoney } from '@/utils/payment-currency';
import type { PaymentSummary } from '../-utils/paymentSummary';
import { summarizeBucketAmount } from '../-utils/paymentSummary';
import { formatDate } from '@/lib/formatters';

/**
 * Every status the cards and the segmented switch can be set to. Three of them describe payment
 * records (paid / pending / failed, plus 'total' for all of them and 'abandoned' for stale
 * checkouts); 'due' and 'upcoming' describe balances — money a learner with access owes, which
 * usually has no payment record at all. Keeping them apart is the whole point: an institute can
 * have ₹85,000 due and zero pending transactions, or ₹5 lakh of abandoned checkouts and nothing owed.
 */
export type SummaryStatusKey =
    | 'total'
    | 'paid'
    | 'outstanding'
    | 'due'
    | 'upcoming'
    | 'pending'
    | 'abandoned'
    | 'failed';

/**
 * What an admin can switch on or off in the card settings (the "All" and Abandoned tabs have no
 * card). 'billed' is the Total card — collected plus still to collect; 'schedule' is the instalment
 * schedule panel under the cards. Neither has a list behind it, so neither is ever a tab or filter.
 */
export type KpiCardKey = Exclude<SummaryStatusKey, 'total' | 'abandoned'> | 'billed' | 'schedule';

/** The statuses that map onto payment records, so they can filter the table. */
export type RecordStatusKey = Exclude<SummaryStatusKey, 'outstanding' | 'due' | 'upcoming'>;

/**
 * Billing figures from the server: what came in, what learners with access still owe, and what
 * falls due next. Drives the Collected / Due / Upcoming cards — payment records alone cannot see an
 * unpaid balance. See fetchBillingSummary.
 */
export interface KpiBilling {
    collected: number;
    /** Overdue right now. */
    due: number;
    /** Falls due within `upcomingDays`. Expected, not yet owed. */
    upcoming: number;
    upcomingDays: number;
    learnersOwing: number;
    learnersUpcoming: number;
    /** Priced one-time plans an admin activated with no payment recorded — a hygiene hint. */
    activatedWithoutPaymentCount: number;
    /**
     * Everything still to collect on live enrolments, whatever its due date. Due and Upcoming are
     * date slices of it — an institute whose instalments all fall due next quarter has Due and
     * Upcoming at zero and lakhs outstanding.
     */
    outstanding: number;
    learnersOutstanding: number;
    /**
     * Everything expected but not yet owed, whatever the date (every future instalment and
     * invoice, plus renewals within the horizon). Absent on an older server.
     */
    upcomingAll?: number;
    learnersUpcomingAll?: number;
    /** Earliest future due date carrying money, yyyy-MM-dd. */
    nextDueDate?: string | null;
    /**
     * The institute runs instalment plans. Their next instalment is often months out, so the
     * 30-day Upcoming would read ₹0 — Upcoming shows every future instalment instead.
     */
    usesInstallments?: boolean;
    /**
     * The institute's fee model: live instalment plans and all live plans across the whole
     * institute, whatever the window (null on an older server). Decides the default row.
     */
    instalmentPlanCount?: number | null;
    livePlanCount?: number | null;
    currency: string;
}

/** Upcoming covers every future instalment rather than the next N days. */
const upcomingIsAllFuture = (billing?: KpiBilling | null): boolean =>
    !!billing?.usesInstallments && typeof billing.upcomingAll === 'number';

/** "6 Sept" this year, "6 Sept 2027" otherwise — without the year, next year's date read as past. */
const formatDueDate = (iso?: string | null): string | null => {
    if (!iso) return null;
    const [y, m, d] = iso.split('-').map(Number);
    if (!y || !m || !d) return null;
    return formatDate(new Date(y, m - 1, d), {
        year: y !== new Date().getFullYear() ? 'numeric' : undefined,
    });
};

/**
 * With the Total card on, four cards (Total, Collected, Due, Upcoming) sit in one row from lg up.
 * Every row without Total keeps exactly the layout it had.
 */
const LG_COLS_WITH_TOTAL: Record<number, string> = {
    4: 'lg:grid-cols-4',
};

/** Tailwind needs literal class names, so the xl column count is looked up, not interpolated. */
const XL_COLS: Record<number, string> = {
    1: 'xl:grid-cols-1',
    2: 'xl:grid-cols-2',
    3: 'xl:grid-cols-3',
    4: 'xl:grid-cols-4',
    5: 'xl:grid-cols-5',
    6: 'xl:grid-cols-6',
    // Only reachable with Total plus all six others on: two even rows rather than 3/3/1.
    7: 'xl:grid-cols-4',
};

interface PaymentKpiCardsProps {
    summary: PaymentSummary;
    /**
     * Source for Collected / Due / Upcoming. Without it Collected falls back to the paid records
     * and the two balance cards show a dash — there is no honest client-side substitute for them.
     */
    billing?: KpiBilling | null;
    isLoading?: boolean;
    /** Which card is currently reflected in the active status filter. */
    activeKey?: SummaryStatusKey;
    /** When given, each record/balance card acts as a one-click filter for the table below. */
    onSelect?: (key: SummaryStatusKey) => void;
    /** Cards the admin chose to show (see useKpiCardPrefs). Omit for the built-in defaults. */
    visibleKeys?: Set<KpiCardKey>;
    className?: string;
}

interface CardDef {
    /** The schedule is a panel, not a card, so it never appears here. */
    key: Exclude<KpiCardKey, 'schedule'>;
    label: string;
    /** One line spelling out what the number actually is, so two "pending"s can't be confused. */
    caption: string;
    /** Balance cards need the server; record cards are computed from the rows on screen. */
    source: 'billing' | 'records';
    /** Which record bucket backs the card when `source` is 'records'. */
    bucket?: 'paid' | 'pending' | 'failed';
}

/**
 * Collected / Outstanding / Due / Upcoming / Pending / Failed.
 *
 * The rule behind Due: a learner owes money only when they have been granted access and an
 * obligation on it is unpaid — an overdue instalment, a lapsed subscription renewal, an unpaid
 * invoice. Pending and Failed are transactions at the gateway, not balances; a stale pending row
 * is an abandoned checkout and is in neither (see the Abandoned segment).
 */
const CARDS: CardDef[] = [
    {
        key: 'billed',
        label: 'Total',
        caption: 'Collected + still to collect',
        source: 'billing',
    },
    {
        key: 'paid',
        label: 'Collected',
        caption: 'Money received',
        source: 'billing',
        bucket: 'paid',
    },
    {
        key: 'outstanding',
        label: 'Outstanding',
        caption: 'Still to collect — every unpaid instalment & invoice',
        source: 'billing',
    },
    {
        key: 'due',
        label: 'Due',
        caption: 'Overdue on instalments, renewals & invoices',
        source: 'billing',
    },
    {
        key: 'upcoming',
        label: 'Upcoming',
        caption: 'Falls due soon — expected, not yet owed',
        source: 'billing',
    },
    {
        key: 'pending',
        label: 'Payment pending',
        caption: 'Checkouts awaiting the gateway',
        source: 'records',
        bucket: 'pending',
    },
    {
        key: 'failed',
        label: 'Failed',
        caption: 'Online transactions declined',
        source: 'records',
        bucket: 'failed',
    },
];

/**
 * Is there money still to collect that is not yet overdue? Only then does Outstanding say
 * something Due does not. A subscription-only institute's outstanding IS its overdue renewals, so
 * the card would just repeat Due — it stays hidden and those screens look exactly as they did.
 */
export const hasNotYetDueBalance = (billing?: KpiBilling | null): boolean =>
    !!billing && billing.outstanding - billing.due > 0.005;

const plural = (n: number, one: string, many: string) =>
    `${n.toLocaleString()} ${n === 1 ? one : many}`;

/**
 * The KPI row shown on both Manage Payments and the Payment Dashboard — same buckets, same maths,
 * same wording, so the two screens can never disagree about how much has been collected.
 */
export function PaymentKpiCards({
    summary,
    billing,
    isLoading,
    activeKey = 'total',
    onSelect,
    visibleKeys,
    className,
}: PaymentKpiCardsProps) {
    // Without the admin's choices the row is the built-in one, which has no Total card.
    const cards = visibleKeys
        ? CARDS.filter((card) => visibleKeys.has(card.key))
        : CARDS.filter(
              (card) =>
                  card.key !== 'billed' &&
                  (card.key !== 'outstanding' || hasNotYetDueBalance(billing))
          );
    const allFuture = upcomingIsAllFuture(billing);
    if (cards.length === 0) return null;
    const money = (amount: number) =>
        formatMoney(amount, billing?.currency ?? '', { maximumFractionDigits: 0 });

    return (
        <StatStrip
            className={cn(
                'grid-cols-1 sm:grid-cols-2',
                (cards.some((card) => card.key === 'billed') && LG_COLS_WITH_TOTAL[cards.length]) ||
                    'lg:grid-cols-3',
                XL_COLS[Math.max(cards.length, 3)],
                className
            )}
        >
            {cards.map((card) => {
                const bucket = card.bucket ? summary[card.bucket] : undefined;
                const recordAmount = bucket ? summarizeBucketAmount(bucket.amountByCurrency) : null;

                let amountDisplay = '—';
                let amountTooltip: string | undefined;
                let meta = '';
                let hint: string | undefined;
                let caption = card.caption;
                // The Total card's collected share, drawn as a bar.
                let progress: number | undefined;

                switch (card.key) {
                    case 'billed': {
                        // Everything billed on live enrolments in view: what came in plus what is
                        // still to collect (overdue, future instalments, unpaid invoices).
                        const total = billing ? billing.collected + billing.outstanding : 0;
                        amountDisplay = billing ? money(total) : '—';
                        if (!billing) {
                            meta = 'Needs the billing summary';
                        } else if (total > 0.005) {
                            progress = billing.collected / total;
                            meta = `${Math.round(progress * 100)}% collected · ${money(
                                billing.outstanding
                            )} to collect`;
                        } else {
                            meta = 'Nothing billed in this view';
                        }
                        break;
                    }
                    case 'paid':
                        // Prefer the server's figure (it also counts invoice payments); the paid
                        // records are the fallback, never the two summed.
                        amountDisplay = billing
                            ? money(billing.collected)
                            : recordAmount?.display || '—';
                        amountTooltip =
                            !billing && recordAmount?.full
                                ? `Total amount: ${recordAmount.full}`
                                : undefined;
                        meta = plural(bucket?.count ?? 0, 'payment', 'payments');
                        break;
                    case 'outstanding':
                        amountDisplay = billing ? money(billing.outstanding) : '—';
                        meta = billing
                            ? plural(billing.learnersOutstanding, 'learner', 'learners')
                            : 'Needs the billing summary';
                        break;
                    case 'due':
                        amountDisplay = billing ? money(billing.due) : '—';
                        meta = billing
                            ? plural(billing.learnersOwing, 'learner owing', 'learners owing')
                            : 'Needs the billing summary';
                        if (billing && billing.activatedWithoutPaymentCount > 0) {
                            hint = `${plural(
                                billing.activatedWithoutPaymentCount,
                                'plan',
                                'plans'
                            )} activated without a recorded payment`;
                        }
                        break;
                    case 'upcoming':
                        if (billing && allFuture) {
                            const next = formatDueDate(billing.nextDueDate);
                            amountDisplay = money(billing.upcomingAll ?? 0);
                            meta = `${plural(billing.learnersUpcomingAll ?? 0, 'learner', 'learners')}${
                                next ? ` · next due ${next}` : ''
                            }`;
                            caption = 'Future instalments — expected, not yet owed';
                            break;
                        }
                        amountDisplay = billing ? money(billing.upcoming) : '—';
                        meta = billing
                            ? `${plural(billing.learnersUpcoming, 'learner', 'learners')} · next ${
                                  billing.upcomingDays
                              } days`
                            : 'Needs the billing summary';
                        break;
                    case 'pending':
                        amountDisplay = recordAmount?.display || '—';
                        amountTooltip = recordAmount?.full
                            ? `Total amount: ${recordAmount.full}`
                            : undefined;
                        meta = plural(bucket?.count ?? 0, 'in progress', 'in progress');
                        if (summary.abandoned.count > 0) {
                            hint = `${plural(
                                summary.abandoned.count,
                                'abandoned checkout',
                                'abandoned checkouts'
                            )} not counted`;
                        }
                        break;
                    case 'failed':
                        amountDisplay = recordAmount?.display || '—';
                        amountTooltip = recordAmount?.full
                            ? `Total amount: ${recordAmount.full}`
                            : undefined;
                        meta = plural(bucket?.count ?? 0, 'declined', 'declined');
                        break;
                }

                // The 30-day Upcoming is informational — there is no list behind it. With
                // instalments it opens the learners and their next instalment.
                // Total has no list of its own.
                const interactive =
                    Boolean(onSelect) &&
                    card.key !== 'billed' &&
                    (card.key !== 'upcoming' || allFuture);

                return (
                    <Stat
                        key={card.key}
                        label={card.label}
                        info={caption}
                        value={<span title={amountTooltip}>{amountDisplay}</span>}
                        hint={meta}
                        tone={
                            card.key === 'due' && billing && billing.due > 0 ? 'danger' : undefined
                        }
                        loading={isLoading}
                        active={interactive && activeKey === card.key}
                        onClick={
                            interactive
                                ? () => {
                                      if (card.key !== 'billed') onSelect?.(card.key);
                                  }
                                : undefined
                        }
                    >
                        {!isLoading && progress !== undefined && (
                            <Meter
                                value={progress * 100}
                                tone="success"
                                label={`${Math.round(progress * 100)}% collected`}
                                className="mt-2"
                            />
                        )}
                        {!isLoading && hint && (
                            <span className="mt-1 text-pretty text-caption text-warning-700">
                                {hint}
                            </span>
                        )}
                    </Stat>
                );
            })}
        </StatStrip>
    );
}
