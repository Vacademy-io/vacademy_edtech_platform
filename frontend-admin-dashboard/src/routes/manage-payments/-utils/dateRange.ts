/**
 * The date window on Manage Payments, as the UTC instants its APIs take. The choices and the
 * calendar are the shared date range bar's (see `@/lib/date-range-presets`).
 */
export interface DateRangeValue {
    /** ISO UTC instant the window opens at. '' = unbounded (all time). */
    start: string;
    /** ISO UTC instant the window closes at. '' = unbounded. */
    end: string;
    preset: 'all' | 'custom';
}

export const ALL_TIME_RANGE: DateRangeValue = { start: '', end: '', preset: 'all' };
