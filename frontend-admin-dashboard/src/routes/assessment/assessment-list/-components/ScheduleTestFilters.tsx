import { Button } from '@/components/ui/button';
import {
    Command,
    CommandEmpty,
    CommandGroup,
    CommandInput,
    CommandItem,
    CommandList,
} from '@/components/ui/command';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { Separator } from '@/components/ui/separator';
import { cn } from '@/lib/utils';
import { MyFilterOption, MyFilterProps } from '@/types/assessments/my-filter';
import { CaretDown, X } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { OptionTick } from '@/components/design-system/option-tick';

// Show the actual choices rather than a bare count — "Biology, Physics" tells an admin
// what the list is showing, "2 selected" makes them open the menu to find out. Past two
// the chip would outgrow its row, so the rest collapse into a +N.
const MAX_VISIBLE_SELECTIONS = 2;

export const ScheduleTestFilters = ({
    label,
    data,
    selectedItems,
    onSelectionChange,
}: MyFilterProps) => {
    const { t } = useTranslation('assessmentScheduleTestFilters');

    const toggleSelection = (option: MyFilterOption) => {
        const updatedItems = selectedItems.some((item) => item.id === option.id)
            ? selectedItems.filter((item) => item.id !== option.id)
            : [...selectedItems, option];
        onSelectionChange(updatedItems);
    };

    const hasSelection = selectedItems.length > 0;
    const visible = selectedItems.slice(0, MAX_VISIBLE_SELECTIONS);
    const overflow = selectedItems.length - visible.length;

    return (
        <Popover>
            <PopoverTrigger asChild>
                <Button
                    variant="outline"
                    // The old trigger used a 32px plus-circle, which read as "add something"
                    // rather than "narrow this list" and dwarfed its own label. A small
                    // filter glyph plus a caret says menu, and the caret is what tells a
                    // keyboard user something opens here.
                    aria-label={
                        hasSelection
                            ? t('trigger.ariaLabelSelected', {
                                  label,
                                  selection: selectedItems.map((item) => item.name).join(', '),
                              })
                            : t('trigger.ariaLabelEmpty', { label })
                    }
                    className={cn(
                        // The look of FilterTrigger, with the picked names inside.
                        'h-9 shrink-0 cursor-pointer gap-2 rounded-md border-input px-3 text-body font-normal text-neutral-900',
                        'transition-colors hover:border-neutral-400 hover:bg-background focus-visible:ring-2 focus-visible:ring-ring/20',
                        hasSelection && 'border-primary-300 bg-primary-50 hover:bg-primary-50'
                    )}
                >
                    <span className="whitespace-nowrap">{label}</span>

                    {hasSelection && (
                        <>
                            <Separator
                                orientation="vertical"
                                className="mx-0.5 h-4 bg-primary-200"
                            />
                            <span className="flex items-center gap-1">
                                {visible.map((item) => (
                                    <span
                                        key={item.id}
                                        className="max-w-28 truncate rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700"
                                    >
                                        {item.name}
                                    </span>
                                ))}
                                {overflow > 0 && (
                                    <span className="rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700">
                                        +{overflow}
                                    </span>
                                )}
                            </span>
                            {/* Clearing one filter should not cost a trip into the menu.
                                Nested inside the trigger, so it stops the click from also
                                opening the popover. */}
                            <span
                                role="button"
                                tabIndex={0}
                                aria-label={t('trigger.clearAriaLabel', { label })}
                                className="ms-0.5 rounded p-0.5 text-neutral-600 hover:bg-primary-100 hover:text-neutral-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                                onClick={(event) => {
                                    event.preventDefault();
                                    event.stopPropagation();
                                    onSelectionChange([]);
                                }}
                                onKeyDown={(event) => {
                                    if (event.key !== 'Enter' && event.key !== ' ') return;
                                    event.preventDefault();
                                    event.stopPropagation();
                                    onSelectionChange([]);
                                }}
                            >
                                <X className="size-3.5" aria-hidden="true" />
                            </span>
                        </>
                    )}

                    {!hasSelection && (
                        <CaretDown
                            className="size-3.5 shrink-0 text-neutral-500"
                            weight="bold"
                            aria-hidden="true"
                        />
                    )}
                </Button>
            </PopoverTrigger>
            <PopoverContent className="w-56 p-0" align="start">
                <Command>
                    <CommandInput
                        placeholder={t('search.placeholder', { label: label.toLowerCase() })}
                    />
                    <CommandList>
                        <CommandEmpty>{t('search.noResults')}</CommandEmpty>
                        <CommandGroup heading={label}>
                            {data?.map((option, idx) => {
                                const isSelected = selectedItems.some(
                                    (item) => item.id === option.id
                                );
                                return (
                                    <CommandItem
                                        key={idx}
                                        onSelect={() => toggleSelection(option)}
                                        className="cursor-pointer gap-2"
                                    >
                                        <OptionTick checked={isSelected} />
                                        <span className="truncate">{option.name}</span>
                                    </CommandItem>
                                );
                            })}
                        </CommandGroup>
                    </CommandList>
                </Command>
            </PopoverContent>
        </Popover>
    );
};
