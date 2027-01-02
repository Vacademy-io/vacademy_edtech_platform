import { useEffect, useState } from 'react';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { CaretDown, Check } from '@phosphor-icons/react';
import { Badge } from '../ui/badge';
import { FormControl, FormField, FormItem, FormLabel } from '../ui/form';
import { type Control } from 'react-hook-form';
import { cn } from '@/lib/utils';

interface Options {
    _id: string | number;
    value: string | number;
    label: string;
}

interface SelectFieldProps {
    form: any; // eslint-disable-line
    className?: string;
    label: string;
    labelStyle?: string;
    name: string;
    options: Options[];
    required?: boolean;
    control: any; // eslint-disable-line
}

export default function MultiSelectDropdown({
    form,
    label,
    labelStyle,
    name,
    options,
    required = false,
    control,
    className,
}: SelectFieldProps) {
    const [selectedOptions, setSelectedOptions] = useState<(string | number)[]>([
        ...form.getValues(name),
    ]);
    const [isOpen, setIsOpen] = useState(false);
    const names = selectedOptions
        .map((value) => options.find((option) => option.value === value)?.label)
        .filter(Boolean);

    const toggleSelection = (value: string | number) => {
        setSelectedOptions((prev) =>
            prev.includes(value) ? prev.filter((item) => item !== value) : [...prev, value]
        );
    };

    useEffect(() => {
        form.setValue(name, selectedOptions);
    }, [selectedOptions]);

    useEffect(() => {
        setSelectedOptions(form.getValues(name));
    }, []);
    return (
        <>
            <FormField
                control={control as Control}
                name={name}
                render={({ field }) => {
                    // Set the default value to the first option if not already set
                    if (!field.value && options && options.length > 0) {
                        field.onChange(options[0]?.value.toString());
                    }

                    return (
                        <FormItem className={cn('w-44', className)}>
                            <FormLabel className={labelStyle}>
                                {label}
                                {required && <span className="ms-0.5 text-danger-600">*</span>}
                            </FormLabel>
                            <Popover open={isOpen} onOpenChange={setIsOpen}>
                                <PopoverTrigger asChild>
                                    <FormControl>
                                        <button
                                            type="button"
                                            className="flex min-h-9 w-full items-center justify-between gap-2 rounded-md border border-input bg-background px-3 py-1.5 text-start text-body text-neutral-900 transition-colors hover:border-neutral-400 focus:outline-none focus-visible:border-primary-500 focus-visible:ring-2 focus-visible:ring-ring/20"
                                        >
                                            {names.length > 0 ? (
                                                <span className="flex min-w-0 flex-wrap gap-1">
                                                    {names.map((value) => (
                                                        <Badge key={value} variant="secondary">
                                                            {value}
                                                        </Badge>
                                                    ))}
                                                </span>
                                            ) : (
                                                <span className="text-neutral-500">
                                                    Select options
                                                </span>
                                            )}
                                            <CaretDown
                                                className="size-3.5 shrink-0 text-neutral-500"
                                                weight="bold"
                                            />
                                        </button>
                                    </FormControl>
                                </PopoverTrigger>
                                <PopoverContent
                                    align="start"
                                    className="max-h-80 w-72 overflow-y-auto overscroll-contain p-1"
                                    onWheel={(e) => e.stopPropagation()}
                                    onTouchMove={(e) => e.stopPropagation()}
                                >
                                    {options.map((option) => (
                                        <button
                                            type="button"
                                            role="menuitemcheckbox"
                                            aria-checked={selectedOptions.includes(option.value)}
                                            key={option.value}
                                            className="flex w-full items-center justify-between gap-2 rounded-md px-2 py-1.5 text-start text-body text-neutral-800 hover:bg-neutral-100"
                                            onClick={() => toggleSelection(option.value)}
                                        >
                                            {option.label}
                                            {selectedOptions.includes(option.value) && (
                                                <Check className="size-4 shrink-0 text-primary-600" />
                                            )}
                                        </button>
                                    ))}
                                </PopoverContent>
                            </Popover>
                        </FormItem>
                    );
                }}
            />
        </>
    );
}
