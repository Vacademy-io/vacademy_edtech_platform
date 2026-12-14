import type { BatchStatus, Pacing } from '@/services/syllabus-tracking';

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

/** 2026-03-25 → "25 Mar 2026"; with `short`, the year is left out. */
export const fmtDate = (iso: string | null | undefined, short = false): string => {
    if (!iso) return '—';
    const [y, m, d] = iso.slice(0, 10).split('-').map(Number);
    if (!y || !m || !d) return iso;
    return short ? `${d} ${MONTHS[m - 1]}` : `${d} ${MONTHS[m - 1]} ${y}`;
};

export const fmtRange = (from: string | null, to: string | null): string => {
    if (!from) return 'Not planned';
    if (!to || from === to) return fmtDate(from);
    const sameYear = from.slice(0, 4) === to.slice(0, 4);
    return `${fmtDate(from, sameYear)} – ${fmtDate(to)}`;
};

export const slotWord = (pacing: Pacing | 'WEEKS' | 'CLASSES', n: number): string =>
    pacing === 'WEEKS' ? (n === 1 ? 'week' : 'weeks') : n === 1 ? 'class' : 'classes';

/** "Weeks 1–12" or "Classes 3–5" (or "Week 4"). */
export const fmtSlots = (pacing: Pacing, first: number | null, last: number | null): string => {
    if (first == null) return '';
    const word = pacing === 'WEEKS' ? 'Week' : 'Class';
    if (last == null || first === last) return `${word} ${first}`;
    return `${word === 'Class' ? 'Classes' : 'Weeks'} ${first}–${last}`;
};

/** One line for the batch status, e.g. "Behind by 5 portions (about 2 weeks)". */
export const statusLine = (s: BatchStatus): string => {
    const p = (n: number) => `${n} ${n === 1 ? 'portion' : 'portions'}`;
    switch (s.state) {
        case 'NOT_STARTED':
            return 'Not started yet';
        case 'ON_SCHEDULE':
            return 'On schedule';
        case 'AHEAD':
            return `Ahead by ${p(s.ahead_portions)}`;
        case 'BEHIND':
            return `Behind by ${p(s.behind_portions)} (about ${s.behind_slots} ${slotWord(s.slot_unit, s.behind_slots)})`;
        default:
            return '';
    }
};

/** Local date as yyyy-mm-dd. */
export const isoToday = (): string => {
    const d = new Date();
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
};

/** "11:00" from "11:00:00". */
export const fmtTime = (t: string | null | undefined): string => (t ? t.slice(0, 5) : '');
