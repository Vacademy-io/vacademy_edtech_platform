import React, { useState, useEffect, useCallback } from 'react';
import dayjs from 'dayjs';
import { useTranslation } from 'react-i18next';
import { ChipToggleGroup } from './chips';
import { MyButton } from './button';
import { Input } from '../ui/input';
import { Label } from '../ui/label';
import { cn } from '@/lib/utils';
import customParseFormat from 'dayjs/plugin/customParseFormat';

dayjs.extend(customParseFormat);

export type DateFilterType =
    | '1 Day'
    | '3 Days'
    | '7 Days'
    | '15 Days'
    | '30 Days'
    | 'Custom'
    | null;

export interface DateRangeResult {
    type: DateFilterType;
    startDate: string; // DD/MM/YYYY format
    endDate: string; // DD/MM/YYYY format
}

interface DateRangeFilterProps {
    onChange: (result: DateRangeResult | null) => void;
    defaultFilter?: DateFilterType;
    className?: string;
}

const FILTER_OPTIONS: Exclude<DateFilterType, null>[] = [
    '1 Day',
    '3 Days',
    '7 Days',
    '15 Days',
    '30 Days',
    'Custom',
];

export function DateRangeFilter({
    onChange,
    defaultFilter = null,
    className = '',
}: DateRangeFilterProps) {
    const { t } = useTranslation('designSystem');
    const [activeFilter, setActiveFilter] = useState<DateFilterType>(defaultFilter);

    // Internally, using YYYY-MM-DD for native input date pickers to work reliably
    const [customStartDate, setCustomStartDate] = useState<string>('');
    const [customEndDate, setCustomEndDate] = useState<string>('');

    // Update parent only when valid range is set
    const updateParent = useCallback(
        (
            type: DateFilterType,
            startStr: string, // YYYY-MM-DD
            endStr: string // YYYY-MM-DD
        ) => {
            if (!type) {
                onChange(null);
                return;
            }

            // Return DD/MM/YYYY formats as strictly requested
            const formattedStart = startStr ? dayjs(startStr).format('DD/MM/YYYY') : '';
            const formattedEnd = endStr ? dayjs(endStr).format('DD/MM/YYYY') : '';

            onChange({
                type,
                startDate: formattedStart,
                endDate: formattedEnd,
            });
        },
        [onChange]
    );

    const handleQuickSelect = useCallback(
        (type: Exclude<DateFilterType, 'Custom' | null>) => {
            setActiveFilter(type);
            const end = dayjs().format('YYYY-MM-DD');
            let start = end;

            switch (type) {
                case '1 Day':
                    start = dayjs().format('YYYY-MM-DD');
                    break;
                case '3 Days':
                    start = dayjs().subtract(2, 'day').format('YYYY-MM-DD');
                    break;
                case '7 Days':
                    start = dayjs().subtract(6, 'day').format('YYYY-MM-DD');
                    break;
                case '15 Days':
                    start = dayjs().subtract(14, 'day').format('YYYY-MM-DD');
                    break;
                case '30 Days':
                    start = dayjs().subtract(29, 'day').format('YYYY-MM-DD');
                    break;
            }

            setCustomStartDate(start);
            setCustomEndDate(end);
            updateParent(type, start, end);
        },
        [updateParent]
    );

    useEffect(() => {
        if (defaultFilter && defaultFilter !== 'Custom') {
            handleQuickSelect(defaultFilter as Exclude<DateFilterType, 'Custom' | null>);
        } else if (defaultFilter === 'Custom') {
            setActiveFilter('Custom');
        }
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, []);

    const handleCustomSelect = () => {
        setActiveFilter('Custom');
        // Do not update parent until start and end date are both selected
        if (customStartDate && customEndDate) {
            updateParent('Custom', customStartDate, customEndDate);
        } else {
            onChange(null); // Not fully selected yet
        }
    };

    const handleCustomDateChange = (isStart: boolean, value: string) => {
        // value is from native input type="date", so format is YYYY-MM-DD
        if (isStart) {
            setCustomStartDate(value);
            if (activeFilter === 'Custom' && value && customEndDate) {
                updateParent('Custom', value, customEndDate);
            }
        } else {
            setCustomEndDate(value);
            if (activeFilter === 'Custom' && customStartDate && value) {
                updateParent('Custom', customStartDate, value);
            }
        }
    };

    const handleClear = () => {
        if (defaultFilter) {
            if (defaultFilter !== 'Custom') {
                handleQuickSelect(defaultFilter as Exclude<DateFilterType, 'Custom' | null>);
            } else {
                setActiveFilter('Custom');
                setCustomStartDate('');
                setCustomEndDate('');
                onChange(null);
            }
        } else {
            setActiveFilter(null);
            setCustomStartDate('');
            setCustomEndDate('');
            updateParent(null, '', '');
        }
    };

    // Determine if we should show the clear button
    const isFilterActive =
        defaultFilter === null
            ? activeFilter !== null // If no default, show if any filter is active
            : activeFilter !== defaultFilter || // If default exists, show if current differs from default
            (activeFilter === 'Custom' && (customStartDate !== '' || customEndDate !== '')); // OR if it's 'Custom' and user entered dates

    return (
        <div className={cn('flex w-full flex-col gap-3', className)}>
            <div className="flex w-full flex-wrap items-center gap-2">
                <ChipToggleGroup
                    size="md"
                    // No option is picked until the person picks one.
                    value={(activeFilter ?? '') as Exclude<DateFilterType, null>}
                    onChange={(option) =>
                        option === 'Custom' ? handleCustomSelect() : handleQuickSelect(option)
                    }
                    options={FILTER_OPTIONS.map((option) => ({
                        value: option,
                        label: t(`dateRange.${option}`),
                    }))}
                />
                {isFilterActive && (
                    <MyButton
                        type="button"
                        buttonType="text"
                        scale="medium"
                        className="sm:min-w-0"
                        onClick={handleClear}
                    >
                        {t('filter.clear')}
                    </MyButton>
                )}
            </div>

            {activeFilter && activeFilter !== 'Custom' && customStartDate && customEndDate && (
                <p className="text-body tabular-nums text-neutral-600">
                    {dayjs(customStartDate).format('DD/MM/YYYY')} –{' '}
                    {dayjs(customEndDate).format('DD/MM/YYYY')}
                </p>
            )}

            {activeFilter === 'Custom' && (
                <div className="flex w-full flex-col gap-4 sm:flex-row">
                    <div className="flex flex-col gap-1.5">
                        <Label htmlFor="date-range-start">{t('dateRange.start')}</Label>
                        <Input
                            id="date-range-start"
                            className="sm:w-44"
                            type="date"
                            value={customStartDate}
                            onChange={(e) => handleCustomDateChange(true, e.target.value)}
                        />
                    </div>
                    <div className="flex flex-col gap-1.5">
                        <Label htmlFor="date-range-end">{t('dateRange.end')}</Label>
                        <Input
                            id="date-range-end"
                            className="sm:w-44"
                            type="date"
                            value={customEndDate}
                            min={customStartDate} // the end cannot be before the start
                            onChange={(e) => handleCustomDateChange(false, e.target.value)}
                        />
                    </div>
                </div>
            )}
        </div>
    );
}

export default DateRangeFilter;
