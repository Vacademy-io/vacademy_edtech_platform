import { useState } from 'react';
import { cn } from '@/lib/utils';
import { Check } from '@phosphor-icons/react';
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
import { FilterTrigger } from './filter-trigger';
import { OptionTick } from './option-tick';
import { useTranslation } from 'react-i18next';

// Define Option type
export interface SelectOption {
    label: string;
    value: string;
}

// Define Props type
export interface SelectChipsProps {
    options: SelectOption[];
    selected: SelectOption[];
    onChange: (selected: SelectOption[]) => void;
    placeholder?: string;
    multiSelect?: boolean;
    className?: string;
    disabled?: boolean;
    clearable?: boolean; // New prop to allow clearing selections for multi-select
    hasClearFilter?: boolean; // New prop to control if filter can be cleared
    fullWidth?: boolean; // Stretch the trigger to fill its container (for grid/form layouts)
    /** Render the list in a body portal (default). Pass false inside a Sheet/Dialog, whose scroll lock otherwise swallows the list's wheel scroll. */
    portal?: boolean;
}

const SelectChips = ({
    options,
    selected,
    onChange,
    placeholder,
    multiSelect = false,
    className,
    disabled = false,
    clearable = true,
    hasClearFilter = true, // Default to true, existing behavior
    fullWidth = false,
    portal = true,
}: SelectChipsProps) => {
    const { t } = useTranslation('designSystem');
    const [open, setOpen] = useState(false);

    const handleSelect = (option: SelectOption) => {
        if (multiSelect) {
            let newSelected = selected.some((s) => s.value === option.value)
                ? selected.filter((s) => s.value !== option.value)
                : [...selected, option];

            // If hasClearFilter is false and the new selection would be empty, prevent clearing
            if (!hasClearFilter && newSelected.length === 0) {
                newSelected = [option]; // Keep the last selected item or the current one if it was the only one
            }
            onChange(newSelected);
        } else {
            if (hasClearFilter && selected.some((s) => s.value === option.value)) {
                onChange([]);
            } else {
                onChange([option]);
            }
            setOpen(false); // Close popover on single select
        }
    };

    const handleClear = () => {
        if (hasClearFilter) {
            // Only allow clear if hasClearFilter is true
            onChange([]);
        }
    };

    const getTriggerLabel = () => {
        if (selected.length === 0) {
            return placeholder ?? t('filter.pick');
        }
        if (multiSelect) {
            if (selected.length === 1) {
                return selected[0]?.label;
            }
            return `${selected.length} ${t('filter.selected')}`;
        }
        return selected[0]?.label || (placeholder ?? t('filter.pick'));
    };

    return (
        <Popover open={open} onOpenChange={setOpen}>
            <PopoverTrigger asChild disabled={disabled}>
                <FilterTrigger
                    role="combobox"
                    aria-expanded={open}
                    label={getTriggerLabel()}
                    active={!fullWidth && hasClearFilter && selected.length > 0}
                    disabled={disabled}
                    className={cn(fullWidth && 'w-full max-w-none', className)}
                />
            </PopoverTrigger>
            <PopoverContent
                className="w-[--radix-popover-trigger-width] p-0"
                align="start"
                portal={portal}
            >
                <Command>
                    <CommandInput placeholder={`${t('filter.search')}…`} />
                    <CommandList>
                        <CommandEmpty>{t('filter.none')}</CommandEmpty>
                        <CommandGroup>
                            {options.map((option) => (
                                <CommandItem
                                    key={option.value}
                                    value={option.label} // value is used for search by CommandInput
                                    onSelect={() => handleSelect(option)}
                                    className="cursor-pointer"
                                >
                                    {multiSelect && (
                                        <OptionTick
                                            checked={selected.some((s) => s.value === option.value)}
                                        />
                                    )}
                                    <span>{option.label}</span>
                                    {!multiSelect &&
                                        selected.some((s) => s.value === option.value) && (
                                            <Check className="ms-auto size-4 text-primary-600" />
                                        )}
                                </CommandItem>
                            ))}
                        </CommandGroup>
                        {(multiSelect || clearable) && selected.length > 0 && hasClearFilter && (
                            <>
                                <CommandSeparator />
                                <CommandGroup>
                                    <CommandItem
                                        onSelect={handleClear}
                                        className="cursor-pointer justify-center font-medium text-neutral-600"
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

export default SelectChips;
