import { DateRangeBar } from '@/components/design-system/date-range-bar';
import { resolveDateRange, type DayRange } from '@/lib/date-range-presets';

/**
 * Report period shared by the learner profile's Reports tab, Learning Reports → Batch and
 * Gamification. Whole days as yyyy-MM-dd.
 */
export const defaultTimeline = (): DayRange => resolveDateRange('last365');

export function ReportTimelineFilter({
    value,
    onChange,
    className,
}: {
    value: DayRange;
    onChange: (next: DayRange) => void;
    className?: string;
}) {
    return (
        <DateRangeBar
            value={value}
            onChange={({ start, end }) => onChange({ start, end })}
            extraPresets={['thisWeek', 'lastWeek', 'thisMonth', 'lastMonth', 'last90', 'last365']}
            disableFuture
            className={className}
        />
    );
}
