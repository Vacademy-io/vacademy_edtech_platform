import { useState } from 'react';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { FilterTrigger } from '@/components/design-system/filter-trigger';
import {
    Command,
    CommandEmpty,
    CommandGroup,
    CommandInput,
    CommandItem,
    CommandList,
} from '@/components/ui/command';
import { OptionTick } from '@/components/design-system/option-tick';

interface CounsellorOption {
    id: string;
    full_name: string;
}

interface CounsellorFilterProps {
    /** Currently selected counsellor userIds. Empty array = all counsellors (no filter). */
    values: string[];
    onChange: (values: string[]) => void;
    /** Counsellor list — usually from `fetchCounselors`. */
    options: CounsellorOption[];
    isLoading?: boolean;
    /** When provided, renders an "Unassigned" entry that can be toggled alongside
     *  specific counsellors. */
    unassignedValue?: string;
}

/** Searchable + scrollable multi-select counsellor combobox used in the leads
 *  filter bar. Stays open while the user checks items; shows a count badge on
 *  the trigger. Selecting "Unassigned" can be combined with other selections. */
export function CounsellorFilter({
    values,
    onChange,
    options,
    isLoading,
    unassignedValue,
}: CounsellorFilterProps) {
    const [open, setOpen] = useState(false);

    const toggle = (id: string) => {
        if (values.includes(id)) {
            onChange(values.filter((v) => v !== id));
        } else {
            onChange([...values, id]);
        }
    };

    const count = values.length;

    return (
        <Popover open={open} onOpenChange={setOpen}>
            <PopoverTrigger asChild>
                <FilterTrigger
                    role="combobox"
                    aria-expanded={open}
                    aria-label="Filter by counsellor"
                    label="Counsellor"
                    count={count}
                />
            </PopoverTrigger>
            <PopoverContent align="start" className="w-64 p-0">
                <Command>
                    <CommandInput placeholder="Search counsellor…" className="h-9" />
                    <CommandList className="max-h-64 overflow-y-auto">
                        <CommandEmpty>
                            {isLoading ? 'Loading counsellors…' : 'No counsellor found.'}
                        </CommandEmpty>
                        {count > 0 && (
                            <CommandItem
                                value="__clear__"
                                onSelect={() => onChange([])}
                                className="cursor-pointer text-neutral-500"
                            >
                                Clear selection
                            </CommandItem>
                        )}
                        <CommandGroup>
                            {unassignedValue && (
                                <CommandItem
                                    value="Unassigned"
                                    onSelect={() => toggle(unassignedValue)}
                                    className="cursor-pointer"
                                >
                                    <OptionTick
                                        checked={values.includes(unassignedValue)}
                                        className="me-2"
                                    />
                                    Unassigned
                                </CommandItem>
                            )}
                            {options.map((c) => (
                                <CommandItem
                                    key={c.id}
                                    value={c.full_name}
                                    onSelect={() => toggle(c.id)}
                                    className="cursor-pointer"
                                >
                                    <OptionTick checked={values.includes(c.id)} className="me-2" />
                                    {c.full_name}
                                </CommandItem>
                            ))}
                        </CommandGroup>
                    </CommandList>
                </Command>
            </PopoverContent>
        </Popover>
    );
}
