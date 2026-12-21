import type { TFunction } from 'i18next';
import { csvCell } from '@/routes/financial-management/student-fees/-utils/fees';
import { formatDate, formatDateTime } from '@/lib/formatters';
import { parseStage, stageWeight } from '@/lib/absence-stage';
import type { AbsenceFollowup, FollowupStatus } from '@/services/absence-followup';

export type FollowupTab = 'OPEN' | 'DONE' | 'CLOSED';
export const FOLLOWUP_TABS: FollowupTab[] = ['OPEN', 'DONE', 'CLOSED'];

/** Stage filter chips: one per UL number / F number present, most urgent first. */
export function stageChips(rows: AbsenceFollowup[]): string[] {
    return Array.from(new Set(rows.map((r) => r.stage).filter((s) => parseStage(s)))).sort(
        (a, b) => stageWeight(b) - stageWeight(a)
    );
}

/** Name, mobile, email, batch or teacher containing the text, case ignored. */
export function matchesFollowupSearch(row: AbsenceFollowup, text: string): boolean {
    const q = text.trim().toLowerCase();
    if (!q) return true;
    return [row.learner_name, row.mobile, row.email, row.batch, ...row.teachers].some((f) =>
        (f ?? '').toLowerCase().includes(q)
    );
}

/** Most urgent stage first (F before UL, higher number first), then the soonest next class. */
export function sortFollowups(rows: AbsenceFollowup[]): AbsenceFollowup[] {
    const next = (r: AbsenceFollowup) =>
        r.next_class_at ? new Date(r.next_class_at).getTime() : Number.POSITIVE_INFINITY;
    return [...rows].sort(
        (a, b) =>
            stageWeight(b.stage) - stageWeight(a.stage) ||
            next(a) - next(b) ||
            (a.learner_name ?? '').localeCompare(b.learner_name ?? '')
    );
}

export function countByStatus(rows: AbsenceFollowup[]): Record<FollowupStatus, number> {
    const out: Record<FollowupStatus, number> = { OPEN: 0, DONE: 0, CLOSED: 0 };
    rows.forEach((r) => {
        if (r.status in out) out[r.status] += 1;
    });
    return out;
}

/** yyyy-MM-dd → "19 Dec 2026" in the active locale, with no UTC shift. */
export function formatDay(
    day: string | null | undefined,
    options?: Intl.DateTimeFormatOptions
): string {
    const [y, m, d] = (day ?? '').split('-').map(Number);
    if (!y || !m || !d) return '';
    return formatDate(new Date(y, m - 1, d), options);
}

export const missedDatesText = (row: AbsenceFollowup): string =>
    row.missed_dates.map((d) => formatDay(d, { year: undefined })).join(', ');

export function followupsCsv(t: TFunction, rows: AbsenceFollowup[]): string {
    const columns: [string, (r: AbsenceFollowup) => string | number | null][] = [
        [t('csv.student'), (r) => r.learner_name],
        [t('csv.mobile'), (r) => r.mobile],
        [t('csv.email'), (r) => r.email],
        [t('csv.stage'), (r) => r.stage],
        [t('csv.missedCount'), (r) => r.missed_count],
        [t('csv.missedDates'), (r) => r.missed_dates.join(' ')],
        [t('csv.startedOn'), (r) => r.started_on],
        [t('csv.days'), (r) => r.days],
        [t('csv.batch'), (r) => r.batch],
        [t('csv.teachers'), (r) => r.teachers.join(', ')],
        [t('csv.nextClass'), (r) => (r.next_class_at ? formatDateTime(r.next_class_at) : null)],
        [t('csv.onLeave'), (r) => (r.next_class_on_leave ? t('csv.yes') : null)],
        [t('csv.status'), (r) => t(`status.${r.status}`)],
        [t('csv.lastFeedback'), (r) => r.last_feedback],
        [t('csv.lastFeedbackBy'), (r) => r.last_feedback_by],
        [
            t('csv.lastFeedbackAt'),
            (r) => (r.last_feedback_at ? formatDateTime(r.last_feedback_at) : null),
        ],
    ];
    return [
        columns.map(([header]) => csvCell(header)).join(','),
        ...rows.map((row) => columns.map(([, read]) => csvCell(read(row))).join(',')),
    ].join('\n');
}
