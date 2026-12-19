import {
    addDays,
    differenceInCalendarDays,
    endOfMonth,
    endOfWeek,
    format,
    isValid,
    parseISO,
    startOfMonth,
    startOfWeek,
    startOfYear,
    subDays,
    subMonths,
    subWeeks,
    subYears,
} from 'date-fns';

/**
 * The one definition of every quick date range in the admin portal. "Last 7 days" is always
 * today plus the 6 days before it, in the user's own timezone, on every page.
 */
export type DateRangePreset =
    | 'hour1'
    | 'hour3'
    | 'hour6'
    | 'hour24'
    | 'today'
    | 'yesterday'
    | 'last7'
    | 'last15'
    | 'last30'
    | 'last90'
    | 'last365'
    | 'next7'
    | 'next15'
    | 'next30'
    | 'thisWeek'
    | 'lastWeek'
    | 'thisMonth'
    | 'lastMonth'
    | 'last3Months'
    | 'last6Months'
    | 'last12Months'
    | 'thisFy'
    | 'thisYear'
    | 'lastYear'
    | 'all'
    | 'custom';

/** Whole local days as yyyy-MM-dd, both inclusive. '' = no limit on that side. */
export interface DayRange {
    start: string;
    end: string;
}

/** A range with the choice it came from, which an exact window such as 24 hours needs. */
export interface PickedRange extends DayRange {
    preset?: DateRangePreset;
}

/**
 * Shown on every page, in this order; Custom always comes last. Where the API takes an exact
 * time, the bar shows "Last 24 hours" in place of Today (see its `exactHours`).
 */
export const BASE_DATE_PRESETS = [
    'today',
    'last7',
    'last15',
    'last30',
] as const satisfies readonly DateRangePreset[];

/** The same choices looking forward, for lists of what is coming up. */
export const FUTURE_DATE_PRESETS = [
    'today',
    'next7',
    'next15',
    'next30',
] as const satisfies readonly DateRangePreset[];

const LAST_DAYS: Partial<Record<DateRangePreset, number>> = {
    today: 1,
    last7: 7,
    last15: 15,
    last30: 30,
    last90: 90,
    last365: 365,
};

const NEXT_DAYS: Partial<Record<DateRangePreset, number>> = {
    next7: 7,
    next15: 15,
    next30: 30,
};

const HOURS: Partial<Record<DateRangePreset, number>> = {
    hour1: 1,
    hour3: 3,
    hour6: 6,
    hour24: 24,
};

export const toDay = (d: Date): string => format(d, 'yyyy-MM-dd');

/** Days in a "today" / "last N days" preset, for APIs that take only a number of days. */
export const presetDays = (preset: DateRangePreset): number | undefined => LAST_DAYS[preset];

/** Hours in an hour preset, for APIs that take an exact start time. */
export const presetHours = (preset: DateRangePreset): number | undefined => HOURS[preset];

/** The "last N days" preset for a day count, or undefined when there is none. */
export const presetForDays = (days: number): DateRangePreset | undefined =>
    (Object.keys(LAST_DAYS) as DateRangePreset[]).find((p) => LAST_DAYS[p] === days);

export const resolveDateRange = (
    preset: Exclude<DateRangePreset, 'custom'>,
    now: Date = new Date()
): DayRange => {
    const end = toDay(now);
    const days = LAST_DAYS[preset];
    if (days) return { start: toDay(subDays(now, days - 1)), end };
    const ahead = NEXT_DAYS[preset];
    if (ahead) return { start: end, end: toDay(addDays(now, ahead - 1)) };
    const hours = HOURS[preset];
    if (hours) return { start: toDay(new Date(now.getTime() - hours * 3_600_000)), end };

    switch (preset) {
        case 'yesterday': {
            const day = toDay(subDays(now, 1));
            return { start: day, end: day };
        }
        // Weeks run Monday to Sunday.
        case 'thisWeek':
            return { start: toDay(startOfWeek(now, { weekStartsOn: 1 })), end };
        case 'lastWeek': {
            const week = subWeeks(now, 1);
            return {
                start: toDay(startOfWeek(week, { weekStartsOn: 1 })),
                end: toDay(endOfWeek(week, { weekStartsOn: 1 })),
            };
        }
        case 'thisMonth':
            return { start: toDay(startOfMonth(now)), end };
        case 'lastMonth': {
            const month = subMonths(now, 1);
            return { start: toDay(startOfMonth(month)), end: toDay(endOfMonth(month)) };
        }
        // Whole months, counting the current one.
        case 'last3Months':
            return { start: toDay(startOfMonth(subMonths(now, 2))), end };
        case 'last6Months':
            return { start: toDay(startOfMonth(subMonths(now, 5))), end };
        case 'last12Months':
            return { start: toDay(startOfMonth(subMonths(now, 11))), end };
        // The financial year runs April to March.
        case 'thisFy': {
            const year = now.getMonth() >= 3 ? now.getFullYear() : now.getFullYear() - 1;
            return { start: toDay(new Date(year, 3, 1)), end };
        }
        case 'thisYear':
            return { start: toDay(startOfYear(now)), end };
        case 'lastYear': {
            const year = subYears(now, 1).getFullYear();
            return { start: `${year}-01-01`, end: `${year}-12-31` };
        }
        default:
            return { start: '', end: '' };
    }
};

/**
 * The preset a range stands for. Hour presets are never inferred: a day range cannot tell
 * "last 1 hour" from "today". Pages that offer them pass the chosen preset themselves.
 */
export const matchDateRange = (
    range: DayRange,
    presets: readonly DateRangePreset[],
    now: Date = new Date()
): DateRangePreset | null =>
    presets.find((preset) => {
        if (preset === 'custom' || HOURS[preset]) return false;
        const r = resolveDateRange(preset, now);
        return r.start === range.start && r.end === range.end;
    }) ?? null;

/** Inclusive day count; 0 when a side is missing, unparseable or reversed. */
export const dayRangeLength = ({ start, end }: DayRange): number => {
    const from = parseISO(start);
    const to = parseISO(end);
    if (!isValid(from) || !isValid(to) || to < from) return 0;
    return differenceInCalendarDays(to, from) + 1;
};

/**
 * The window to ask for. An hour choice is exact: that many hours up to now. Anything else runs
 * from local midnight of the first day to the last millisecond of the last one. Keep the result
 * in state or a memo, since an hour window moves with the clock.
 */
export const dayRangeToDates = (
    { start, end, preset }: PickedRange,
    now: Date = new Date()
): { from?: Date; to?: Date } => {
    const hours = preset && HOURS[preset];
    if (hours) return { from: new Date(now.getTime() - hours * 3_600_000), to: now };
    // A date that does not exist (a hand-edited link) counts as no limit on that side.
    const at = (day: string, time: string) => {
        const date = new Date(`${day}T${time}`);
        return day && isValid(date) ? date : undefined;
    };
    return { from: at(start, '00:00:00'), to: at(end, '23:59:59.999') };
};

/** The same window as UTC instants, for APIs that take a date with a time. '' = no limit. */
export const dayRangeToIso = (range: PickedRange, now?: Date): DayRange => {
    const { from, to } = dayRangeToDates(range, now);
    return { start: from?.toISOString() ?? '', end: to?.toISOString() ?? '' };
};

/**
 * The hour choice a stored window came from, for pages that keep only its two instants. Whole
 * days end at 23:59:59, so they never measure an exact number of hours.
 */
export const hourPresetBetween = (
    start?: string | number,
    end?: string | number
): DateRangePreset | undefined => {
    if (!start || !end) return undefined;
    const hours = (new Date(end).getTime() - new Date(start).getTime()) / 3_600_000;
    return (Object.keys(HOURS) as DateRangePreset[]).find((p) => HOURS[p] === hours);
};

/** "12 Dec 2026", in the app language. The one date style for date ranges. */
export const formatDay = (day: string, language = 'en'): string => {
    const date = parseISO(day);
    if (!isValid(date)) return '';
    return new Intl.DateTimeFormat(language.startsWith('en') ? 'en-GB' : language, {
        day: '2-digit',
        month: 'short',
        year: 'numeric',
    }).format(date);
};

/** "12 Dec – 18 Dec 2026": the year once when both days share it. */
export const formatDayRange = ({ start, end }: DayRange, language = 'en'): string => {
    const last = formatDay(end, language);
    if (start === end) return last;
    if (start.slice(0, 4) !== end.slice(0, 4)) return `${formatDay(start, language)} – ${last}`;
    const first = new Intl.DateTimeFormat(language.startsWith('en') ? 'en-GB' : language, {
        day: '2-digit',
        month: 'short',
    }).format(parseISO(start));
    return `${first} – ${last}`;
};

/**
 * What a date box shows while someone types: digits get their slashes (18122026 → 18/12/2026),
 * and a single-digit day or month is padded once its slash is typed (1/2/ → 01/02/).
 */
export const maskTypedDay = (text: string, previous = ''): string => {
    if (/^\d{4}-\d{2}-\d{2}$/.test(text)) return dayToTyped(text);
    // Deleting: leave it alone, or the slash would come straight back.
    if (text.length < previous.length) return text;
    const digits = text
        .replace(/[^\d]+/g, '/')
        .split('/')
        .map((part, i, parts) => (i < parts.length - 1 && part.length === 1 ? `0${part}` : part))
        .join('')
        .slice(0, 8);
    return [digits.slice(0, 2), digits.slice(2, 4), digits.slice(4)]
        .filter((part, i) => part || i === 0)
        .join('/');
};

/** dd/mm/yyyy → yyyy-MM-dd, or undefined until it is a real, complete date. */
export const typedToDay = (text: string): string | undefined => {
    const match = /^(\d{2})\/(\d{2})\/((?:19|2\d)\d{2})$/.exec(text);
    if (!match) return undefined;
    const day = `${match[3]}-${match[2]}-${match[1]}`;
    return isValid(parseISO(day)) ? day : undefined;
};

/** yyyy-MM-dd → dd/mm/yyyy. */
export const dayToTyped = (day: string): string => day.split('-').reverse().join('/');
