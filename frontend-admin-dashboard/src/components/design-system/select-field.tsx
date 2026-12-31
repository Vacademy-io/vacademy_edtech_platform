import { FormControl, FormField, FormItem, FormLabel, FormMessage } from '@/components/ui/form';
import {
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
    Select,
} from '@/components/ui/select';
import { cn } from '@/lib/utils';
import { type Control } from 'react-hook-form';

interface Options {
    _id: string | number;
    value: string | number;
    label: string;
}

interface SelectFieldProps {
    className?: string;
    label: string;
    labelStyle?: string;
    name: string;
    options: Options[];
    required?: boolean;
    onSelect?: (value: string) => void;
    // eslint-disable-next-line
    control: any;
    disabled?: boolean;
    selectFieldForInvite?: boolean;
}

const SelectField: React.FC<SelectFieldProps> = ({
    label,
    labelStyle,
    name,
    options,
    required = false,
    control,
    onSelect,
    disabled = false,
    className,
    selectFieldForInvite = false,
}) => (
    <FormField
        control={control as Control}
        name={name}
        render={({ field }) => {
            return (
                <FormItem
                    className={
                        !selectFieldForInvite
                            ? cn('w-full sm:w-44', className)
                            : cn('flex items-center')
                    }
                >
                    <FormLabel
                        className={cn(
                            selectFieldForInvite && !labelStyle ? 'w-full sm:w-80' : 'block',
                            labelStyle
                        )}
                    >
                        {label}
                        {required && <span className="ms-0.5 text-danger-600">*</span>}
                    </FormLabel>
                    <FormControl>
                        <Select
                            onValueChange={(value) => {
                                field.onChange(value);
                                if (onSelect !== null && onSelect !== undefined) {
                                    onSelect(value);
                                }
                            }}
                            disabled={disabled}
                            value={field.value}
                        >
                            <SelectTrigger>
                                <SelectValue placeholder={`Select ${label}`} />
                            </SelectTrigger>
                            <SelectContent className="w-full">
                                {options.map((option) => (
                                    <SelectItem
                                        className={className}
                                        key={option._id}
                                        value={option?.value?.toString()}
                                    >
                                        {option.label}
                                    </SelectItem>
                                ))}
                            </SelectContent>
                        </Select>
                    </FormControl>
                    <FormMessage />
                </FormItem>
            );
        }}
    />
);

export default SelectField;
