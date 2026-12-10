/**
 * Schedule model shared by the recipe builder, the Settings recipe form and the Manage Payments
 * report dialog: the seven frequencies, the cron each one becomes, and the report window each one
 * should cover. Kept free of imports from the recipe files so none of them can form a cycle.
 */

export type ScheduleFrequency =
    | 'daily'
    | 'weekly'
    | 'fortnightly'
    | 'monthly'
    | 'quarterly'
    | 'half_yearly'
    | 'yearly';

/** What a daily report covers: the day so far (send it in the evening) or the day before (send it in the morning). */
export type DailyCovers = 'TODAY' | 'PREVIOUS_DAY';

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
    /** IANA zone the cron runs in (e.g. "Asia/Kolkata"). Defaults to Asia/Kolkata. */
    timezone?: string;
}


export const DEFAULT_TIMEZONE = 'Asia/Kolkata';

export function buildCron(answers: ScheduleAnswers): string {
    const [hStr, mStr] = answers.timeOfDay.split(':');
    const h = Number(hStr ?? '9');
    const m = Number(mStr ?? '0');
    const day = Math.min(28, Math.max(1, answers.dayOfMonth ?? 1));
    switch (answers.frequency) {
        case 'daily':
            return `0 ${m} ${h} * * ?`;
        case 'weekly':
            return `0 ${m} ${h} ? * ${answers.dayOfWeek ?? 'MON'}`;
        // 1st and 16th: every day lands in exactly one half, in 28- to 31-day months alike.
        case 'fortnightly':
            return `0 ${m} ${h} 1,16 * ?`;
        // Calendar quarters (Jan, Apr, Jul, Oct) and halves (Jan, Jul), matching the report windows.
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

/**
 * The window a payment report should cover so that consecutive runs tile with no gap and no
 * overlap (the backend resolves these tokens in the schedule's timezone). Quarterly, half-yearly
 * and yearly are whole calendar months ending last month.
 */
export function periodFor(schedule?: ScheduleAnswers): string {
    switch (schedule?.frequency) {
        case 'daily':
            return schedule.dailyCovers === 'TODAY' ? 'TODAY' : 'PREVIOUS_DAY';
        case 'weekly':
            return 'LAST_7_DAYS';
        case 'fortnightly':
            return 'PREVIOUS_HALF_MONTH';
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

const MONTH_NAMES = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

function hourText(h: number): string {
    const twelve = h % 12 === 0 ? 12 : h % 12;
    return `${twelve}:00 ${h < 12 ? 'AM' : 'PM'}`;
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
    if (dom === '?' && mon === '*') return `every ${dow}${at}`;
    if (dom === '1,16' && mon === '*') return `the 1st and 16th of every month${at}`;
    if (/^\d+$/.test(dom ?? '')) {
        if (mon === '*') return `day ${dom} of every month${at}`;
        if (mon === '1/3') return `day ${dom} of Jan, Apr, Jul and Oct${at}`;
        if (mon === '1/6') return `day ${dom} of Jan and Jul${at}`;
        if (/^\d+$/.test(mon ?? '') && Number(mon) >= 1 && Number(mon) <= 12) {
            return `${dom} ${MONTH_NAMES[Number(mon) - 1]} every year${at}`;
        }
    }
    return cron ?? 'a custom schedule';
}
