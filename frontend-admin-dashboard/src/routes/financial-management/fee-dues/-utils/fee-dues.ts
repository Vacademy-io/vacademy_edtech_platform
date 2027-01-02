import type { TFunction } from 'i18next';
import { csvCell, formatDay, money } from '@/routes/financial-management/student-fees/-utils/fees';
import type { FeeDue } from '../-services/fee-dues';

export type DuesTab = 'overdue' | 'due_today';

/** Name, email, mobile or invoice number containing the text, case ignored. */
export function matchesSearch(row: FeeDue, text: string): boolean {
    const q = text.trim().toLowerCase();
    if (!q) return true;
    return [row.learner_name, row.email, row.mobile, row.invoice_number].some((field) =>
        (field ?? '').toLowerCase().includes(q)
    );
}

/** One total per currency, largest first: currencies never add up. */
export function totalsByCurrency(
    rows: FeeDue[],
    fallback = ''
): { currency: string; total: number }[] {
    const totals = new Map<string, number>();
    rows.forEach((row) => {
        const currency = row.currency || fallback;
        totals.set(currency, (totals.get(currency) ?? 0) + (Number(row.amount) || 0));
    });
    return [...totals.entries()]
        .map(([currency, total]) => ({ currency, total }))
        .sort((a, b) => b.total - a.total);
}

/** "₹12,500 + AED 300" */
export const totalsText = (rows: FeeDue[], fallback = ''): string =>
    totalsByCurrency(rows, fallback)
        .map(({ currency, total }) => money(total, currency, fallback))
        .join(' + ');

/** What the Reminders column says: the hold's end date, "ended" when it has none, else nothing. */
export function holdText(t: TFunction, row: FeeDue): string | null {
    if (!row.held) return null;
    return row.hold_until
        ? t('heldUntil', { date: formatDay(row.hold_until) })
        : t('heldUntilEnded');
}

export function duesCsv(t: TFunction, rows: FeeDue[], tab: DuesTab): string {
    const columns: [string, (row: FeeDue) => string | number | null][] = [
        [t('csv.student'), (r) => r.learner_name],
        [t('csv.email'), (r) => r.email],
        [t('csv.mobile'), (r) => r.mobile],
        [t('csv.invoiceNumber'), (r) => r.invoice_number],
        [t('csv.description'), (r) => r.description],
        [t('csv.amount'), (r) => r.amount],
        [t('csv.currency'), (r) => r.currency],
        [t('csv.dueDate'), (r) => r.due_date],
        ...(tab === 'overdue'
            ? [[t('csv.daysOverdue'), (r: FeeDue) => r.days_overdue] as [string, (row: FeeDue) => number]]
            : []),
        [
            t('csv.heldUntil'),
            (r) => (r.held ? r.hold_until || t('csv.heldUntilEnded') : null),
        ],
    ];
    return [
        columns.map(([header]) => csvCell(header)).join(','),
        ...rows.map((row) => columns.map(([, read]) => csvCell(read(row))).join(',')),
    ].join('\n');
}
