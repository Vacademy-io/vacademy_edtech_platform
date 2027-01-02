import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { cn } from '@/lib/utils';

const ALL = '__all__';

interface FilterSelectProps {
    /** What it filters by. It is the button's text while nothing is picked. */
    label: string;
    /** '' when nothing is picked. */
    value: string;
    onChange: (value: string) => void;
    options: readonly { value: string; label: string }[];
    /** The first choice, which clears the filter. The label when left out. */
    allLabel?: string;
    /** For screen readers, when the label alone does not say what is filtered. */
    ariaLabel?: string;
    disabled?: boolean;
    className?: string;
}

/**
 * Filter a list by one thing. Words only, as wide as its words, and tinted while it narrows the
 * list. For several picks at once use `MultiSelectFilter`; for two to five short choices `Segmented`.
 */
export function FilterSelect({
    label,
    value,
    onChange,
    options,
    allLabel,
    ariaLabel,
    disabled,
    className,
}: FilterSelectProps) {
    return (
        <Select
            value={value || ALL}
            onValueChange={(next) => onChange(next === ALL ? '' : next)}
            disabled={disabled}
        >
            <SelectTrigger
                aria-label={ariaLabel ?? label}
                className={cn(
                    'w-auto max-w-52',
                    value && 'border-primary-300 bg-primary-50',
                    className
                )}
            >
                <SelectValue>
                    {value ? options.find((o) => o.value === value)?.label ?? value : label}
                </SelectValue>
            </SelectTrigger>
            <SelectContent>
                <SelectItem value={ALL}>{allLabel ?? label}</SelectItem>
                {options.map((option) => (
                    <SelectItem key={option.value} value={option.value}>
                        {option.label}
                    </SelectItem>
                ))}
            </SelectContent>
        </Select>
    );
}
