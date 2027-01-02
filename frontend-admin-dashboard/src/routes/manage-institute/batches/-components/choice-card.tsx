/**
 * One option of a Create Batch "existing / new" choice, drawn as a card. Must sit
 * inside a RadioGroup: the radio is real, the whole card is its label. Same look as
 * the design system's ChoiceCard.
 */
import { RadioGroupItem } from '@/components/ui/radio-group';
import { cn } from '@/lib/utils';
import type { Icon } from '@phosphor-icons/react';

interface ChoiceCardProps {
    id: string;
    value: string;
    selected: boolean;
    disabled?: boolean;
    icon: Icon;
    title: string;
    description: string;
}

export const ChoiceCard = ({
    id,
    value,
    selected,
    disabled = false,
    icon: OptionIcon,
    title,
    description,
}: ChoiceCardProps) => (
    <label
        htmlFor={id}
        className={cn(
            'flex items-start gap-3 rounded-lg border bg-card p-3.5 transition-colors',
            selected
                ? 'border-primary-500 ring-1 ring-inset ring-primary-500'
                : 'border-neutral-200',
            !selected && !disabled && 'hover:border-neutral-300 hover:bg-neutral-50',
            disabled ? 'cursor-not-allowed opacity-60' : 'cursor-pointer'
        )}
    >
        <OptionIcon
            size={20}
            className={cn('shrink-0', selected ? 'text-primary-600' : 'text-neutral-500')}
        />
        <span className="flex min-w-0 flex-1 flex-col gap-0.5">
            <span className="text-body font-semibold text-neutral-900">{title}</span>
            <span className="text-pretty text-caption text-neutral-600">{description}</span>
        </span>
        <RadioGroupItem value={value} id={id} disabled={disabled} className="mt-0.5" />
    </label>
);
