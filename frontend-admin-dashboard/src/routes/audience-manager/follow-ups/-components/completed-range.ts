import { dayRangeToDates, resolveDateRange, type DateRangePreset } from '@/lib/date-range-presets';
import {
    LEAD_RANGE_PRESETS,
    leadRangeDates,
    leadRangeParam,
} from '@/routes/audience-manager/recent-leads/-components/recent-leads-search';

/**
 * The date range of the Completed tile. Same values the leads pages use, plus Today, which is
 * the default: completed work is reviewed day by day.
 */
export const COMPLETED_CUSTOM_RANGE = 'CUSTOM';
export const COMPLETED_DEFAULT_RANGE = 'TODAY';

export const COMPLETED_PRESETS: Record<string, DateRangePreset> = {
    ...LEAD_RANGE_PRESETS,
    [COMPLETED_DEFAULT_RANGE]: 'today',
};

export const completedParam = (preset: DateRangePreset): string =>
    preset === 'today' ? COMPLETED_DEFAULT_RANGE : leadRangeParam(preset);

/** yyyy-MM-dd bounds for a choice; '7' is today and the six days before it. */
export const completedRangeForPreset = (range: string): { from: string; to: string } => {
    if (range !== COMPLETED_DEFAULT_RANGE) return leadRangeDates(range);
    const { start, end } = resolveDateRange('today');
    return { from: start, to: end };
};

/** The window as instants. `to` is exclusive — the backend compares closed_at < to. */
export const completedWindow = (
    range: string,
    customFrom: string,
    customTo: string
): { closedFrom?: string; closedTo?: string } => {
    const { from: start, to: end } =
        range === COMPLETED_CUSTOM_RANGE
            ? { from: customFrom, to: customTo }
            : completedRangeForPreset(range);
    if (!start || !end) return {};
    const preset = COMPLETED_PRESETS[range];
    const { from, to } = dayRangeToDates({ start, end, preset });
    if (!from || !to) return {};
    // Whole days end a millisecond before midnight; step past it so the last day is complete.
    const closedTo = preset === 'hour24' ? to : new Date(to.getTime() + 1);
    return { closedFrom: from.toISOString(), closedTo: closedTo.toISOString() };
};
