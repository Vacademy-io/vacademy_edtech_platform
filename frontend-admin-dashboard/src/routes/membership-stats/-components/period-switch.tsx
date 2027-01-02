import { startOfDay } from 'date-fns';
import { Segmented } from '@/components/design-system/segmented';

type Period = '1h' | 'today' | '7d' | '30d' | 'all';

const HOUR = 3_600_000;
const HOURS: Partial<Record<Period, number>> = { '1h': 1, '7d': 7 * 24, '30d': 30 * 24 };

const rangeOf = (period: Period): { start: string; end: string } => {
    if (period === 'all') return { start: '', end: '' };
    const now = new Date();
    const start =
        period === 'today' ? startOfDay(now) : new Date(now.getTime() - HOURS[period]! * HOUR);
    return { start: start.toISOString(), end: now.toISOString() };
};

/** Which quick period the two dates are, or none when they were picked by hand. */
export const periodOf = (start: string, end: string): Period | '' => {
    if (!start && !end) return 'all';
    if (!start || !end) return '';
    const from = new Date(start);
    const to = new Date(end);
    if (Math.abs(Date.now() - to.getTime()) > HOUR) return '';
    if (from.getTime() === startOfDay(to).getTime()) return 'today';
    const hours = (to.getTime() - from.getTime()) / HOUR;
    // Within two hours, so a clock change inside the period does not matter.
    const match = Object.entries(HOURS).find(
        ([, length]) => Math.abs(hours - length) < Math.min(2, length / 2)
    );
    return (match?.[0] as Period | undefined) ?? '';
};

/** The quick periods above the invite and expiry lists. */
export const PeriodSwitch = ({
    label,
    names,
    start,
    end,
    onPick,
}: {
    label: string;
    names: Record<Period, string>;
    start: string;
    end: string;
    onPick: (range: { start: string; end: string }) => void;
}) => (
    <Segmented<Period | ''>
        label={label}
        value={periodOf(start, end)}
        onChange={(period) => period && onPick(rangeOf(period))}
        options={(Object.keys(names) as Period[]).map((value) => ({ value, label: names[value] }))}
    />
);
