import type { ReactNode } from 'react';
import type { Icon } from '@phosphor-icons/react';
import { Check } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';

interface ChoiceCardProps {
    title: ReactNode;
    /** What picking it means, in a sentence. */
    description?: ReactNode;
    /** Only when it helps to tell the options apart. Never on a coloured tile. */
    icon?: Icon;
    selected: boolean;
    onSelect: () => void;
    /** Several can be picked at once: the mark is a square instead of a circle. */
    multiple?: boolean;
    /** Inside an element with `role="radiogroup"`. */
    role?: 'radio';
    disabled?: boolean;
    /** After the title: "Recommended", a price. */
    meta?: ReactNode;
    className?: string;
    'data-testid'?: string;
    children?: ReactNode;
}

/**
 * One of a few options that each need a sentence. The picked one is outlined in the
 * institute's colour and ticked. For options that are one word long use `Segmented`.
 */
export function ChoiceCard({
    title,
    description,
    icon: OptionIcon,
    selected,
    onSelect,
    multiple = false,
    role,
    disabled = false,
    meta,
    className,
    'data-testid': testId,
    children,
}: ChoiceCardProps) {
    return (
        <button
            type="button"
            role={role}
            aria-checked={role ? selected : undefined}
            aria-pressed={role ? undefined : selected}
            disabled={disabled}
            data-testid={testId}
            onClick={onSelect}
            className={cn(
                'flex size-full items-start gap-3 rounded-lg border bg-card p-3.5 text-start transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
                selected
                    ? 'border-primary-500 ring-1 ring-inset ring-primary-500'
                    : 'border-neutral-200 enabled:hover:border-neutral-300 enabled:hover:bg-neutral-50',
                disabled && 'cursor-not-allowed opacity-60',
                className
            )}
        >
            {OptionIcon && (
                <OptionIcon
                    size={20}
                    className={cn('shrink-0', selected ? 'text-primary-600' : 'text-neutral-500')}
                />
            )}
            <span className="min-w-0 flex-1">
                <span className="flex flex-wrap items-center gap-x-2 text-body font-semibold text-neutral-900">
                    {title}
                    {meta}
                </span>
                {description && (
                    <span className="mt-0.5 block text-pretty text-caption text-neutral-600">
                        {description}
                    </span>
                )}
                {children}
            </span>
            <span
                aria-hidden
                className={cn(
                    'mt-0.5 flex size-4 shrink-0 items-center justify-center border',
                    multiple ? 'rounded-sm' : 'rounded-full',
                    selected
                        ? 'border-primary bg-primary text-primary-foreground'
                        : 'border-neutral-300 bg-card'
                )}
            >
                {selected && <Check size={10} weight="bold" />}
            </span>
        </button>
    );
}
