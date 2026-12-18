import { DateRangeBar } from '@/components/design-system/date-range-bar';
import { useTranslation } from 'react-i18next';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import { formatDate } from '@/lib/formatters';
import { USAGE_MAX_DAYS, parseDay, type UsageRange } from './usageApi';

export function dayLabel(value: string): string {
    const date = parseDay(value);
    return date ? formatDate(date) : value;
}

/**
 * The date range bar (at most USAGE_MAX_DAYS days) and, for an admin of several institutes,
 * the "My schools" switch.
 */
export function RangeControls({
    range,
    onRange,
    canCompare,
    comparing,
    onCompare,
}: {
    range: UsageRange;
    onRange: (range: UsageRange) => void;
    canCompare: boolean;
    comparing: boolean;
    onCompare: (on: boolean) => void;
}) {
    const { t } = useTranslation('settingsClassroomPanels');

    return (
        <div className="flex flex-col gap-3 lg:flex-row lg:items-center lg:justify-between">
            <DateRangeBar
                value={{ start: range.from, end: range.to }}
                onChange={({ start, end }) => onRange({ from: start, to: end })}
                extraPresets={['last90', 'thisWeek', 'lastWeek']}
                maxDays={USAGE_MAX_DAYS}
                disableFuture
            />
            {canCompare && (
                <div className="flex shrink-0 items-center gap-2">
                    <Switch
                        id="classroom-usage-my-schools"
                        checked={comparing}
                        onCheckedChange={onCompare}
                    />
                    <Label
                        htmlFor="classroom-usage-my-schools"
                        className="text-body text-neutral-700"
                    >
                        {t('usage.mySchools.label')}
                    </Label>
                </div>
            )}
        </div>
    );
}
