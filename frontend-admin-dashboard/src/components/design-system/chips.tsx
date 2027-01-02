import type { Icon } from '@phosphor-icons/react';
import React, { ReactNode, useEffect, useState } from 'react';
import { cn } from '@/lib/utils';
import { useCompactMode } from '@/hooks/use-compact-mode';
import {
    InputChipsProps,
    FilterChipsProps,
    ChipsProps,
    ChipsWrapperProps,
} from './utils/types/chips-types';
import { useTranslation } from 'react-i18next';
import { ActivityStatusData } from './utils/constants/chips-data';
import {
    Command,
    CommandEmpty,
    CommandGroup,
    CommandInput,
    CommandItem,
    CommandList,
    CommandSeparator,
} from '../ui/command';
import { Popover, PopoverContent, PopoverTrigger } from '../ui/popover';
import { ActivityStatus } from './utils/types/chips-types';
import { StatusPill } from './status-chips';
import { FilterTrigger } from './filter-trigger';
import { Segmented } from './segmented';
import { OptionTick } from './option-tick';

export const ChipsWrapper = ({ children, className }: ChipsWrapperProps) => {
    const { isCompact } = useCompactMode();
    return (
        <div
            className={cn(
                'inline-flex shrink-0 cursor-pointer items-center justify-center gap-2 rounded-md border border-input bg-background font-medium text-neutral-700 transition-colors',
                isCompact ? 'h-6 px-1.5 py-0.5 text-caption' : 'h-8 px-3 py-1.5 text-body',
                className
            )}
        >
            {children}
        </div>
    );
};

/** One picked / idle / switched-off look for every chip that filters something. */
const chipState = (selected: boolean, disabled?: boolean) =>
    disabled
        ? 'cursor-not-allowed border-neutral-200 text-neutral-400'
        : selected
          ? 'border-primary-300 bg-primary-50 text-primary-700'
          : 'hover:border-neutral-400 hover:bg-neutral-50';

const Chips = ({
    label,
    trailingIcon,
    leadingIcon,
    avatarAddress,
    selected,
    disabled,
    className,
}: ChipsProps) => {
    return (
        <ChipsWrapper
            className={cn(
                avatarAddress && 'rounded-full',
                chipState(!!selected, disabled),
                className
            )}
        >
            {leadingIcon && React.createElement(leadingIcon, { className: 'size-4' })}

            {avatarAddress && (
                <div className="size-5 overflow-hidden rounded-full">
                    <img src={avatarAddress} className="size-5 object-cover" alt="" />
                </div>
            )}

            {label && <div className="flex items-center text-body font-medium">{label}</div>}
            {trailingIcon && React.createElement(trailingIcon, { className: 'size-4' })}
        </ChipsWrapper>
    );
};

export const InputChips = (props: InputChipsProps) => {
    return <Chips {...props} />;
};

export const FilterChips = ({
    label,
    filterList,
    selectedFilters,
    disabled,
    clearFilters,
    handleSelect,
    handleClearFilters,
    onSearchChange,
    shouldFilter = true,
    onOpenChange,
    closeOnSelect = false,
}: FilterChipsProps & {
    onSearchChange?: (value: string) => void;
    shouldFilter?: boolean;
    onOpenChange?: (open: boolean) => void;
    // When true, the popover closes after each item selection. Opt-in so existing
    // multi-select call sites that rely on the popover staying open are unaffected.
    closeOnSelect?: boolean;
}) => {
    const { t } = useTranslation('designSystem');
    const [open, setOpen] = useState(false);

    useEffect(() => {
        if (clearFilters) handleClearFilters && handleClearFilters();
    }, [clearFilters]);

    const handleOpenChange = (next: boolean) => {
        setOpen(next);
        onOpenChange && onOpenChange(next);
    };

    return (
        <Popover open={open} onOpenChange={handleOpenChange}>
            <PopoverTrigger asChild>
                <FilterTrigger
                    label={
                        <>
                            {label}
                            {selectedFilters.length > 0 && (
                                <span className="sr-only">
                                    {` ${selectedFilters.length} ${t('filter.selected')}`}
                                </span>
                            )}
                        </>
                    }
                    count={selectedFilters.length}
                    disabled={disabled}
                />
            </PopoverTrigger>
            <PopoverContent className="w-56 p-0" align="start">
                <Command shouldFilter={shouldFilter}>
                    <CommandInput placeholder={t('filter.search')} onValueChange={onSearchChange} />
                    <CommandList>
                        <CommandEmpty>{t('filter.none')}</CommandEmpty>
                        <CommandGroup>
                            {filterList?.map((option) => (
                                <CommandItem
                                    key={option.id}
                                    onSelect={() => {
                                        handleSelect && handleSelect(option);
                                        if (closeOnSelect) setOpen(false);
                                    }}
                                >
                                    <OptionTick
                                        checked={selectedFilters.some(
                                            (filter) => filter.id == option.id
                                        )}
                                    />
                                    <span>{option.label}</span>
                                </CommandItem>
                            ))}
                        </CommandGroup>
                        {selectedFilters.length > 0 && (
                            <>
                                <CommandSeparator />
                                <CommandGroup>
                                    <CommandItem
                                        onSelect={handleClearFilters}
                                        className="justify-center font-medium text-neutral-600"
                                    >
                                        {t('filter.clear')}
                                    </CommandItem>
                                </CommandGroup>
                            </>
                        )}
                    </CommandList>
                </Command>
            </PopoverContent>
        </Popover>
    );
};

/** A status name from the API ("PAYMENT_PENDING") as words, for calls that pass no label. */
const statusWords = (status: string) => {
    const words = status.replace(/_/g, ' ').toLowerCase();
    return words.charAt(0).toUpperCase() + words.slice(1);
};

export const StatusChips = ({
    status,
    children,
    className,
    showIcon = true,
}: {
    status:
    | ActivityStatus
    | 'ACTIVE'
    | 'TERMINATED'
    | 'INACTIVE'
    | 'EVALUATED'
    | 'PAYMENT_PENDING'
    | 'PAID';
    children?: ReactNode;
    className?: string;
    showIcon?: boolean;
}) => {
    const normalizedStatus =
        status === 'ACTIVE'
            ? 'active'
            : status === 'INACTIVE'
                ? 'inactive'
                : (status as ActivityStatus);

    const statusData = ActivityStatusData[normalizedStatus];

    if (!statusData) {
        return null;
    }

    return (
        <StatusPill
            tone={statusData.tone}
            dot={showIcon}
            className={cn('inline-flex shrink-0', className)}
        >
            {children ? children : statusWords(status)}
        </StatusPill>
    );
};

/**
 * ChipToggleGroup — single-select row, drawn by `Segmented`. New code uses `Segmented`.
 *
 * Use for inline "All / Pending / Completed / Live"-style filters where exactly
 * one option is active at a time. Replaces the hand-rolled patterns previously
 * inlined in Tests, Courses (level filter), and Full History. Different from
 * `FilterChips` above, which is a popover-based multi-select.
 *
 * @example
 *   <ChipToggleGroup
 *     value={activeFilter}
 *     onChange={setActiveFilter}
 *     options={[
 *       { value: 'ALL', label: 'All' },
 *       { value: 'PENDING', label: 'Pending', icon: Clock },
 *       { value: 'LIVE', label: 'Live', icon: Radio },
 *     ]}
 *   />
 */
export interface ChipToggleOption<V extends string = string> {
    value: V;
    label: string;
    icon?: React.ComponentType<{ className?: string }>;
}

export interface ChipToggleGroupProps<V extends string = string> {
    value: V;
    onChange: (value: V) => void;
    options: ChipToggleOption<V>[];
    disabled?: boolean;
    className?: string;
    ariaLabel?: string;
    /** `sm` (default) for a side panel or a card; `md` beside 36px fields. */
    size?: 'sm' | 'md';
    /** Kept for older calls: there is one look. */
    variant?: 'filled' | 'outline';
}

export function ChipToggleGroup<V extends string = string>({
    value,
    onChange,
    options,
    disabled,
    className,
    ariaLabel,
    size = 'sm',
}: ChipToggleGroupProps<V>) {
    return (
        <Segmented
            label={ariaLabel}
            size={size === 'md' ? 'default' : 'small'}
            className={className}
            value={value}
            onChange={onChange}
            options={options.map((option) => ({
                value: option.value,
                label: option.label,
                icon: option.icon as Icon | undefined,
                disabled,
            }))}
        />
    );
}

export const PaymentStatusChips = ({ status }: { status: string }) => {
    const statusData = ActivityStatusData[status as ActivityStatus];

    if (!statusData) {
        return null;
    }

    return (
        <StatusPill tone={statusData.tone} className="inline-flex shrink-0">
            {statusWords(status)}
        </StatusPill>
    );
};
