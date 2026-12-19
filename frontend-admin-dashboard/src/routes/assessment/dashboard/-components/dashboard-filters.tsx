import { ArrowClockwise, X } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { DateRangeBar } from '@/components/design-system/date-range-bar';
import { cn } from '@/lib/utils';
import {
    MultiSelectPopover,
    type MultiSelectOption,
} from '@/routes/study-library/live-session/feedback/-components/multi-select-popover';
import { MAX_DASHBOARD_RANGE_DAYS } from '@/routes/study-library/live-session/-utils/dashboard-format';

interface DashboardFiltersProps {
    startDate: string;
    endDate: string;
    onRangeChange: (start: string, end: string) => void;
    batchOptions: MultiSelectOption[];
    selectedBatchIds: string[];
    onBatchChange: (ids: string[]) => void;
    typeOptions: MultiSelectOption[];
    selectedTypes: string[];
    onTypeChange: (modes: string[]) => void;
    batchesTerm: string;
    isFetching: boolean;
    onRefresh: () => void;
}

/**
 * One filter row above every chart: the shared date range bar (incl. "next 7
 * days" for what is coming up), batches and test types.
 */
export function DashboardFilters({
    startDate,
    endDate,
    onRangeChange,
    batchOptions,
    selectedBatchIds,
    onBatchChange,
    typeOptions,
    selectedTypes,
    onTypeChange,
    batchesTerm,
    isFetching,
    onRefresh,
}: DashboardFiltersProps) {
    const { t } = useTranslation('assessmentDashboard');
    const hasSelection = selectedBatchIds.length > 0 || selectedTypes.length > 0;

    return (
        <div className="flex flex-col gap-3">
            <div className="flex flex-wrap items-center justify-between gap-3">
                <DateRangeBar
                    value={{ start: startDate, end: endDate }}
                    onChange={({ start, end }) => onRangeChange(start, end)}
                    extraPresets={['next7']}
                    maxDays={MAX_DASHBOARD_RANGE_DAYS}
                />

                <div className="flex flex-wrap items-center gap-2">
                    <MultiSelectPopover
                        label={batchesTerm}
                        options={batchOptions}
                        selected={selectedBatchIds}
                        onChange={onBatchChange}
                        allText={t('filters.allOf', { term: batchesTerm })}
                        selectAll
                    />
                    <MultiSelectPopover
                        label={t('filters.types')}
                        options={typeOptions}
                        selected={selectedTypes}
                        onChange={onTypeChange}
                        allText={t('filters.allTypes')}
                        searchable={false}
                    />
                    {hasSelection && (
                        <MyButton
                            type="button"
                            buttonType="text"
                            scale="small"
                            onClick={() => {
                                onBatchChange([]);
                                onTypeChange([]);
                            }}
                        >
                            <X size={14} />
                            {t('filters.clear')}
                        </MyButton>
                    )}
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        layoutVariant="icon"
                        onClick={onRefresh}
                        disabled={isFetching}
                        aria-label={t('filters.refresh')}
                        title={t('filters.refresh')}
                        className="bg-white"
                    >
                        <ArrowClockwise size={16} className={cn(isFetching && 'animate-spin')} />
                    </MyButton>
                </div>
            </div>
        </div>
    );
}
