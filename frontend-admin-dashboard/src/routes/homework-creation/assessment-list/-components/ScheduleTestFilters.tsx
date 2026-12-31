import { FilterTrigger } from '@/components/design-system/filter-trigger';
import {
    Command,
    CommandEmpty,
    CommandGroup,
    CommandInput,
    CommandItem,
    CommandList,
} from '@/components/ui/command';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { MyFilterOption, MyFilterProps } from '@/types/assessments/my-filter';
import { useTranslation } from 'react-i18next';
import { OptionTick } from '@/components/design-system/option-tick';

export const ScheduleTestFilters = ({
    label,
    data,
    selectedItems,
    onSelectionChange,
}: MyFilterProps) => {
    const { t } = useTranslation('homeworkCreationScheduleTestFilters');

    const toggleSelection = (option: MyFilterOption) => {
        const updatedItems = selectedItems.some((item) => item.id === option.id)
            ? selectedItems.filter((item) => item.id !== option.id)
            : [...selectedItems, option];
        onSelectionChange(updatedItems);
    };

    return (
        <Popover>
            <PopoverTrigger asChild>
                <FilterTrigger label={label} count={selectedItems.length} />
            </PopoverTrigger>
            <PopoverContent className="w-56 p-0" align="start">
                <Command>
                    <CommandInput placeholder={t('search.placeholder', { label })} />
                    <CommandList>
                        <CommandEmpty>{t('search.noResults')}</CommandEmpty>
                        <CommandGroup heading={label}>
                            {data?.map((option, index) => {
                                const isSelected = selectedItems.some(
                                    (item) => item.id === option.id
                                );
                                return (
                                    <CommandItem
                                        key={index}
                                        onSelect={() => toggleSelection(option)}
                                    >
                                        <OptionTick checked={isSelected} className="me-2" />
                                        {option.name}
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
