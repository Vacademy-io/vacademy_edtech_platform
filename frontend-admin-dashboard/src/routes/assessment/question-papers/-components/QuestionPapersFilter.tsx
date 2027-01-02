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
import { FilterOption, FilterProps } from '@/types/assessments/question-paper-filter';
import { useTranslation } from 'react-i18next';
import { OptionTick } from '@/components/design-system/option-tick';

export const QuestionPapersFilter = ({
    label,
    data,
    selectedItems,
    onSelectionChange,
}: FilterProps) => {
    const { t } = useTranslation('assessmentQuestionPapersFilter');
    const toggleSelection = (option: FilterOption) => {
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
                    <CommandInput placeholder={t('searchPlaceholder', { label })} />
                    <CommandList>
                        <CommandEmpty>{t('noResults')}</CommandEmpty>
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
