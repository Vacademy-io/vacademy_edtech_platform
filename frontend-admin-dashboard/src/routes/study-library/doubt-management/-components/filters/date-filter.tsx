import { useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { DateRangeBar } from '@/components/design-system/date-range-bar';
import {
    dayRangeToIso,
    hourPresetBetween,
    resolveDateRange,
    toDay,
    type PickedRange,
} from '@/lib/date-range-presets';
import { useDoubtFilters } from '../../-stores/filter-store';

const localDay = (iso?: string) => (iso ? toDay(new Date(iso)) : '');

export const DateFilter = () => {
    const { t } = useTranslation('studyLibraryDateFilter');
    const { filters, updateFilters } = useDoubtFilters();

    // Sent as exact instants: a bare date reads as UTC midnight on the server, which drops
    // the last day of the range.
    const setRange = (range: PickedRange) => {
        const { start, end } = dayRangeToIso(range);
        updateFilters({ start_date: start, end_date: end });
    };

    // Opens on the last 7 days.
    useEffect(() => {
        const { start, end } = dayRangeToIso(resolveDateRange('last7'));
        updateFilters({ start_date: start, end_date: end });
    }, [updateFilters]);

    return (
        <div className="flex min-w-0 flex-wrap items-center gap-2">
            <span className="text-caption font-semibold text-neutral-600">{t('label.date')}</span>
            <DateRangeBar
                value={{ start: localDay(filters.start_date), end: localDay(filters.end_date) }}
                preset={hourPresetBetween(filters.start_date, filters.end_date)}
                onChange={setRange}
                exactHours
                extraPresets={['last365']}
                disableFuture
            />
        </div>
    );
};
