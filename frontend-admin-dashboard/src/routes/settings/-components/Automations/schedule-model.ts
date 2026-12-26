/**
 * Schedule model shared by the recipe builder, the Settings recipe form and the Manage Payments
 * report dialog: the seven frequencies, the cron each one becomes, and the report window each one
 * should cover. Kept free of imports from the recipe files so none of them can form a cycle.
 */

export type ScheduleFrequency =
    | 'daily'
    | 'weekly'
    | 'fortnightly'
    | 'every_n_days'
    | 'monthly'
    | 'bimonthly'
    | 'quarterly'
    | 'half_yearly'
    | 'yearly';

/** What a daily report covers: the day so far (send it in the evening) or the day before (send it in the morning). */
export type DailyCovers = 'TODAY' | 'PREVIOUS_DAY';

/**
 * How much history each report mail covers. `AUTO` is the natural window of the chosen frequency
 * (monthly = last month, weekly = last 7 days…); the others are rolling windows of whole calendar
 * months ending last month, or everything up to yesterday (`ALL_TIME`).
 */
export type ReportCovers =
    | 'AUTO'
    | 'PREVIOUS_MONTH'
    | 'PREVIOUS_2_MONTHS'
    | 'PREVIOUS_3_MONTHS'
    | 'PREVIOUS_6_MONTHS'
    | 'PREVIOUS_12_MONTHS'
    | 'ALL_TIME';

export const REPORT_COVERS_OPTIONS: { value: ReportCovers; label: string }[] = [
    { value: 'PREVIOUS_MONTH', label: 'Last month' },
    { value: 'PREVIOUS_2_MONTHS', label: 'Last 2 months' },
    { value: 'PREVIOUS_3_MONTHS', label: 'Last 3 months' },
    { value: 'PREVIOUS_6_MONTHS', label: 'Last 6 months' },
    { value: 'PREVIOUS_12_MONTHS', label: 'Last 12 months' },
    { value: 'ALL_TIME', label: 'All time (everything up to yesterday)' },
];

export interface ScheduleAnswers {
    frequency: ScheduleFrequency;
    /** HH:MM in 24-hour format, e.g. "09:00". */
    timeOfDay: string;
    /** Quartz day-of-week token (MON, TUE, ...). Only used when frequency === 'weekly'. */
    dayOfWeek?: string;
    /** 1–28. Used by monthly, quarterly, half-yearly and yearly. Twice-a-month is always the 1st and 16th. */
    dayOfMonth?: number;
    /** 1–12. Only used when frequency === 'yearly'. */
    month?: number;
    /** Only used when frequency === 'daily'. Defaults to the previous day. */
    dailyCovers?: DailyCovers;
    /** 2–365. Only used when frequency === 'every_n_days': every N days at the chosen hour. */
    everyDays?: number;
    /** IANA zone the cron runs in (e.g. "Asia/Kolkata"). Defaults to Asia/Kolkata. */
    timezone?: string;
    /** What each mail covers. Unset or `AUTO` = the natural window of the frequency. */
    covers?: ReportCovers;
}


export const DEFAULT_TIMEZONE = 'Asia/Kolkata';

export function buildCron(answers: ScheduleAnswers): string {
    const [hStr, mStr] = answers.timeOfDay.split(':');
    const h = Number(hStr ?? '9');
    const m = Number(mStr ?? '0');
    const day = Math.min(28, Math.max(1, answers.dayOfMonth ?? 1));
    switch (answers.frequency) {
        // "Every N days" is an INTERVAL schedule (see scheduleShape): this daily cron only fixes the
        // hour and the first run; the scheduler then steps N days from each run.
        case 'daily':
        case 'every_n_days':
            return `0 ${m} ${h} * * ?`;
        case 'weekly':
            return `0 ${m} ${h} ? * ${answers.dayOfWeek ?? 'MON'}`;
        // 1st and 16th: every day lands in exactly one half, in 28- to 31-day months alike.
        case 'fortnightly':
            return `0 ${m} ${h} 1,16 * ?`;
        // Calendar quarters (Jan, Apr, Jul, Oct) and halves (Jan, Jul), matching the report windows.
        case 'bimonthly':
            return `0 ${m} ${h} ${day} 1/2 ?`;
        case 'quarterly':
            return `0 ${m} ${h} ${day} 1/3 ?`;
        case 'half_yearly':
            return `0 ${m} ${h} ${day} 1/6 ?`;
        case 'yearly':
            return `0 ${m} ${h} ${day} ${Math.min(12, Math.max(1, answers.month ?? 1))} ?`;
        default:
            return `0 ${m} ${h} ${day} * ?`;
    }
}

export function clampDays(n: number | undefined): number {
    const v = Math.round(Number(n ?? 15));
    return Math.min(365, Math.max(2, Number.isFinite(v) ? v : 15));
}

/** The schedule fields a workflow needs: a cron, or an "every N days" interval. */
export function scheduleShape(answers: ScheduleAnswers): {
    schedule_type: 'CRON' | 'INTERVAL';
    cron_expression: string;
    interval_minutes?: number;
} {
    if (answers.frequency === 'every_n_days') {
        return {
            schedule_type: 'INTERVAL',
            cron_expression: buildCron(answers),
            interval_minutes: clampDays(answers.everyDays) * 1440,
        };
    }
    return { schedule_type: 'CRON', cron_expression: buildCron(answers) };
}

/**
 * The window a payment report should cover so that consecutive runs tile with no gap and no
 * overlap (the backend resolves these tokens in the schedule's timezone). Quarterly, half-yearly
 * and yearly are whole calendar months ending last month.
 */
export function periodFor(schedule?: ScheduleAnswers): string {
    // An explicit "report covers" choice wins. A daily schedule keeps its own today / yesterday pick.
    if (schedule?.covers && schedule.covers !== 'AUTO' && schedule.frequency !== 'daily') {
        return schedule.covers;
    }
    switch (schedule?.frequency) {
        case 'daily':
            return schedule.dailyCovers === 'TODAY' ? 'TODAY' : 'PREVIOUS_DAY';
        case 'weekly':
            return 'LAST_7_DAYS';
        case 'every_n_days':
            return `LAST_${clampDays(schedule.everyDays)}_DAYS`;
        case 'fortnightly':
            return 'PREVIOUS_HALF_MONTH';
        case 'bimonthly':
            return 'PREVIOUS_2_MONTHS';
        case 'quarterly':
            return 'PREVIOUS_3_MONTHS';
        case 'half_yearly':
            return 'PREVIOUS_6_MONTHS';
        case 'yearly':
            return 'PREVIOUS_12_MONTHS';
        default:
            return 'PREVIOUS_MONTH';
    }
}

const WEEKDAYS: Record<string, string> = {
    MON: 'Monday',
    TUE: 'Tuesday',
    WED: 'Wednesday',
    THU: 'Thursday',
    FRI: 'Friday',
    SAT: 'Saturday',
    SUN: 'Sunday',
};

const MONTH_NAMES = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

function hourText(h: number): string {
    const twelve = h % 12 === 0 ? 12 : h % 12;
    return `${twelve}:00 ${h < 12 ? 'AM' : 'PM'}`;
}

/**
 * Plain words for a stored schedule row (cron, or an "every N days" interval whose cron holds
 * the hour). Falls back to {@link describeCron} for plain crons.
 */
export function describeSchedule(
    cron: string | null | undefined,
    scheduleType?: string | null,
    intervalMinutes?: number | null
): string {
    if ((scheduleType ?? '').toUpperCase() === 'INTERVAL' && intervalMinutes && intervalMinutes % 1440 === 0) {
        const days = intervalMinutes / 1440;
        const daily = describeCron(cron); // "every day at 9:00 AM"
        const at = daily.startsWith('every day') ? daily.slice('every day'.length) : '';
        return `every ${days} days${at}`;
    }
    return describeCron(cron);
}

/** Plain-words version of a cron produced by {@link buildCron}; anything else is shown as stored. */
export function describeCron(cron: string | null | undefined): string {
    const parts = (cron ?? '').trim().split(/\s+/);
    if (parts.length < 6) return cron ?? 'a custom schedule';
    const [, , hourRaw, dom, mon, dow] = parts;
    const hour = Number(hourRaw);
    if (!Number.isInteger(hour) || hour < 0 || hour > 23) return cron ?? 'a custom schedule';
    const at = ` at ${hourText(hour)}`;
    if (dom === '*' && mon === '*') return `every day${at}`;
    if (dom === '?' && mon === '*') return `every ${WEEKDAYS[dow ?? ''] ?? dow}${at}`;
    if (dom === '1,16' && mon === '*') return `the 1st and 16th of every month${at}`;
    if (/^\d+$/.test(dom ?? '')) {
        if (mon === '*') return `day ${dom} of every month${at}`;
        if (mon === '1/2') return `day ${dom} of every other month (Jan, Mar, May...)${at}`;
        if (mon === '1/3') return `day ${dom} of Jan, Apr, Jul and Oct${at}`;
        if (mon === '1/6') return `day ${dom} of Jan and Jul${at}`;
        if (/^\d+$/.test(mon ?? '') && Number(mon) >= 1 && Number(mon) <= 12) {
            return `${dom} ${MONTH_NAMES[Number(mon) - 1]} every year${at}`;
        }
    }
    return cron ?? 'a custom schedule';
}
