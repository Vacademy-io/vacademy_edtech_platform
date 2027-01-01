import type { TFunction } from 'i18next';
import { formatMoney } from '@/utils/payment-currency';
import type { DisplaySettingsData } from '@/types/display-settings';
import { withShown } from '@/lib/display-settings/menu-visibility';
import type { StatusType } from '@/components/design-system/status-chips';
import type { FeeLearner, FeeMoney, FeeStatus } from '../-services/student-fees';
import { formatDate } from '@/lib/formatters';
import type { OutstandingLearner } from '@/services/payment-logs';

export const STATUS_CHIP: Record<FeeStatus, StatusType> = {
    OVERDUE: 'DANGER',
    DUE_SOON: 'WARNING',
    PENDING: 'WARNING',
    UNRECORDED: 'WARNING',
    PAID: 'SUCCESS',
    NOTHING_DUE: 'INFO',
    NO_PLAN: 'INFO',
};

export const money = (amount: number, currency?: string | null, fallback = ''): string =>
    formatMoney(amount, currency || fallback, { maximumFractionDigits: 0 });

/**
 * One figure across currencies: "₹3,49,079 + AED 1". Currencies never add up, so each keeps its
 * own amount; the ones at zero are left out.
 */
export function moneyAcross(
    rows: FeeMoney[],
    pick: (row: FeeMoney) => number,
    fallback = ''
): string {
    const parts = rows.filter((row) => pick(row) > 0);
    if (parts.length === 0) return money(0, rows[0]?.currency, fallback);
    return parts.map((row) => money(pick(row), row.currency, fallback)).join(' + ');
}

/** What the balance sheet needs to show a learner; the rest it fetches itself. */
export const asBalanceLearner = (l: FeeLearner): OutstandingLearner => ({
    user_id: l.user_id,
    full_name: l.full_name,
    email: l.email,
    mobile_number: l.mobile_number,
    course_name: l.course_name,
    payment_type: l.payment_type,
    plan_status: null,
    billed: l.total,
    paid: l.paid,
    due: l.overdue,
    upcoming: l.due_soon,
    plan_count: l.plan_count,
    pending_installments: l.pending_installments,
    next_due_date: l.next_due_date,
    outstanding: l.pending,
    next_due_amount: l.next_due_amount,
    currency: l.currency,
});

/** 0-100. Only meaningful within one currency. */
export const paidPercent = (paid: number, total: number): number =>
    total > 0 ? Math.min(100, Math.round((paid / total) * 100)) : 0;

/** A server calendar date (YYYY-MM-DD), shown as that day in every time zone. */
export function formatDay(day?: string | null): string {
    const [y, m, d] = (day ?? '').split('-').map(Number);
    if (!y || !m || !d) return '';
    return formatDate(new Date(y, m - 1, d));
}

/**
 * The number as WhatsApp wants it: digits with a country code, no plus. A bare ten-digit number
 * is taken as Indian only where the fee is in rupees; otherwise it is sent as stored.
 */
export function whatsAppNumber(phone?: string | null, currency?: string | null): string {
    const digits = (phone ?? '').replace(/\D/g, '').replace(/^0+/, '');
    return digits.length === 10 && currency === 'INR' ? `91${digits}` : digits;
}

/** The reminder text: what is overdue, else what falls due next, else a plain greeting. */
export function reminderText(
    t: TFunction,
    learner: FeeLearner,
    institute: string,
    currency: string
): string {
    const base = { name: learner.full_name || '', institute };
    if (learner.overdue > 0) {
        return t('reminder.overdue', {
            ...base,
            amount: money(learner.overdue, learner.currency, currency),
            date: formatDay(learner.overdue_since),
        });
    }
    if (learner.next_due_amount && learner.next_due_date) {
        return t('reminder.upcoming', {
            ...base,
            amount: money(learner.next_due_amount, learner.currency, currency),
            date: formatDay(learner.next_due_date),
        });
    }
    return t('reminder.hello', base);
}

/** A spreadsheet runs a cell that starts with one of these as a formula; a quote keeps it text. */
export const csvCell = (value: string | number | null | undefined): string => {
    let text = String(value ?? '');
    if (typeof value === 'string' && /^[=+\-@\t\r]/.test(text)) text = `'${text}`;
    return /[",\n\r]/.test(text) ? `"${text.replace(/"/g, '""')}"` : text;
};

export function feesCsv(t: TFunction, rows: FeeLearner[], showCentre: boolean): string {
    const columns: [string, (row: FeeLearner) => string | number | null][] = [
        [t('col.name'), (r) => r.full_name],
        [t('col.enrollmentNumber'), (r) => r.enrollment_number],
        [t('col.phone'), (r) => r.mobile_number],
        [t('col.parentPhone'), (r) => r.parent_mobile_number],
        [t('col.email'), (r) => r.email],
        [
            t('col.batch'),
            (r) =>
                r.batches
                    .map((b) => b.name)
                    .filter(Boolean)
                    .join('; '),
        ],
        ...(showCentre
            ? [
                  [
                      t('col.centre'),
                      (r: FeeLearner) =>
                          r.centres
                              .map((c) => c.name)
                              .filter(Boolean)
                              .join('; '),
                  ] as [string, (row: FeeLearner) => string],
              ]
            : []),
        [t('col.feeType'), (r) => r.payment_type],
        [t('col.status'), (r) => t(`status.${r.status}`)],
        [t('col.currency'), (r) => r.currency],
        [t('col.total'), (r) => r.total],
        [t('col.paid'), (r) => r.paid],
        [t('col.pending'), (r) => r.pending],
        [t('col.overdue'), (r) => r.overdue],
        [t('col.daysOverdue'), (r) => r.days_overdue || null],
        [t('col.nextDue'), (r) => r.next_due_date],
        [t('col.nextDueAmount'), (r) => r.next_due_amount],
        [t('col.pendingInstallments'), (r) => r.pending_installments || null],
        [t('col.lastPayment'), (r) => r.last_payment_date],
    ];
    return [
        columns.map(([header]) => csvCell(header)).join(','),
        ...rows.map((row) => columns.map(([, read]) => csvCell(read(row))).join(',')),
    ].join('\n');
}

// ------------------------------------------------------------------ who may open the page

export const FEES_TAB = 'membership-management';
export const FEES_PAGE = 'student-fees-sub';

/** Whether a role's menu shows Student Fees. The server decides by the same two switches. */
export function showsStudentFees(settings: DisplaySettingsData): boolean {
    const tab = settings.sidebar?.find((item) => item.id === FEES_TAB);
    return (
        tab?.visible === true &&
        tab.subTabs?.find((page) => page.id === FEES_PAGE)?.visible !== false
    );
}

/**
 * Switches Student Fees on or off for a role and nothing else. Turning it on for a role that
 * did not have the tab keeps the tab's other pages off: those are not limited to a centre by
 * themselves, so they must stay a separate decision. Turning off the last page hides the tab.
 */
export function withStudentFees(settings: DisplaySettingsData, on: boolean): DisplaySettingsData {
    const tabWasOn = settings.sidebar?.find((item) => item.id === FEES_TAB)?.visible === true;
    const next: DisplaySettingsData = {
        ...settings,
        sidebar: (settings.sidebar ?? []).map((item) => {
            if (item.id !== FEES_TAB) return item;
            const subTabs = (item.subTabs ?? []).map((page) => {
                if (page.id === FEES_PAGE) return { ...page, visible: on };
                return on && !tabWasOn ? { ...page, visible: false } : page;
            });
            return {
                ...item,
                subTabs,
                visible: on ? true : tabWasOn && subTabs.some((page) => page.visible !== false),
            };
        }),
    };
    return on ? withShown(next, { kind: 'group', id: 'FINANCE' }, true) : next;
}
