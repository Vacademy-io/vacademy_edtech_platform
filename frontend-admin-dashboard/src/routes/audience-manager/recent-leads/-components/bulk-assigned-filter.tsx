import { useTranslation } from 'react-i18next';
import { UsersThree } from '@phosphor-icons/react';
import { endOfDay, startOfDay, subDays } from 'date-fns';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';

/** When a bulk assign handed the lead over. Empty = no filter. */
export const BULK_ASSIGNED_VALUES = ['any', 'today', 'yesterday', '7d', '30d'] as const;
export type BulkAssignedValue = (typeof BULK_ASSIGNED_VALUES)[number];
const NO_FILTER = 'none';

export const toBulkAssignedValue = (raw?: string): BulkAssignedValue | '' =>
    BULK_ASSIGNED_VALUES.find((v) => v === raw) ?? '';

/** The request fields for a choice; empty object when the filter is off. */
export const bulkAssignedParams = (
    value: BulkAssignedValue | '',
    now: Date = new Date()
): {
    bulk_assigned?: boolean;
    bulk_assigned_from_local?: string;
    bulk_assigned_to_local?: string;
} => {
    if (!value) return {};
    if (value === 'any') return { bulk_assigned: true };
    const from = { today: 0, yesterday: 1, '7d': 6, '30d': 29 }[value];
    const to = value === 'yesterday' ? 1 : 0;
    return {
        bulk_assigned: true,
        bulk_assigned_from_local: startOfDay(subDays(now, from)).toISOString(),
        bulk_assigned_to_local: endOfDay(subDays(now, to)).toISOString(),
    };
};

export const useBulkAssignedLabel = () => {
    const { t } = useTranslation('audienceManagerRecentLeadsPage');
    const defaults: Record<BulkAssignedValue, string> = {
        any: 'Bulk assigned: any time',
        today: 'Bulk assigned: today',
        yesterday: 'Bulk assigned: yesterday',
        '7d': 'Bulk assigned: last 7 days',
        '30d': 'Bulk assigned: last 30 days',
    };
    return (value: BulkAssignedValue) =>
        t(`filters.bulkAssigned.${value}`, { defaultValue: defaults[value] });
};

export const BulkAssignedFilter = ({
    value,
    onChange,
}: {
    value: BulkAssignedValue | '';
    onChange: (value: BulkAssignedValue | '') => void;
}) => {
    const { t } = useTranslation('audienceManagerRecentLeadsPage');
    const label = useBulkAssignedLabel();
    return (
        <Select value={value || NO_FILTER} onValueChange={(v) => onChange(toBulkAssignedValue(v))}>
            <SelectTrigger className="h-10 w-56">
                <UsersThree className="mr-1.5 size-4 shrink-0 text-neutral-400" />
                <SelectValue />
            </SelectTrigger>
            <SelectContent>
                <SelectItem value={NO_FILTER}>
                    {t('filters.bulkAssigned.none', { defaultValue: 'Any assignment' })}
                </SelectItem>
                {BULK_ASSIGNED_VALUES.map((v) => (
                    <SelectItem key={v} value={v}>
                        {label(v)}
                    </SelectItem>
                ))}
            </SelectContent>
        </Select>
    );
};
