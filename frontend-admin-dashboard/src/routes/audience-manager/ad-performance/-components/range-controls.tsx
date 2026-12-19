/**
 * Report window: the shared date range bar. The window lives in the URL (range/from/to), so a
 * link to this screen opens the same window.
 */
import { DateRangeBar, type DateRangeChange } from '@/components/design-system/date-range-bar';
import type { AdRange } from '../index';
import { MAX_RANGE_DAYS, type ReportWindow } from './ad-performance-utils';

export function RangeControls({
    window: reportWindow,
    onRangeChange,
    onCustomChange,
}: {
    window: ReportWindow;
    onRangeChange: (range: AdRange) => void;
    onCustomChange: (from: string, to: string) => void;
}) {
    const onChange = ({ preset, start, end }: DateRangeChange) => {
        // These three keep moving with the calendar when the link is opened later.
        if (preset === 'last7') onRangeChange('7d');
        else if (preset === 'last30') onRangeChange('30d');
        else if (preset === 'thisFy') onRangeChange('season');
        else onCustomChange(start, end);
    };

    return (
        <DateRangeBar
            value={{ start: reportWindow.from, end: reportWindow.to }}
            onChange={onChange}
            extraPresets={['thisFy']}
            maxDays={MAX_RANGE_DAYS}
            disableFuture
        />
    );
}
