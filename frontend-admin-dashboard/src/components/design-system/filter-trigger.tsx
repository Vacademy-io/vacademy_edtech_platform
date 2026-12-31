import * as React from 'react';
import { CaretDown, Lock } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';

export interface FilterTriggerProps
    extends Omit<React.ButtonHTMLAttributes<HTMLButtonElement>, 'children'> {
    /** What the list is filtered by or, once picked, the value itself. */
    label: React.ReactNode;
    /** How many are picked, shown after the label. Above zero it also tints the button. */
    count?: number;
    /** Tints the button without a number, for a filter that shows its own value. */
    active?: boolean;
    /** Set by the page: it shows a lock and cannot be changed. */
    locked?: boolean;
}

/**
 * The button of a filter that opens a menu. It looks the same as `FilterSelect`, so every control
 * in a filter row has one height and one picked look.
 */
export const FilterTrigger = React.forwardRef<HTMLButtonElement, FilterTriggerProps>(
    ({ label, count = 0, active, locked, className, type = 'button', ...props }, ref) => (
        <button
            ref={ref}
            type={type}
            className={cn(
                'inline-flex h-9 max-w-52 shrink-0 items-center justify-between gap-2 rounded-md border border-input bg-background px-3 text-start text-sm text-neutral-900 transition-colors hover:border-neutral-400 focus-visible:border-primary-500 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring/20 disabled:cursor-not-allowed disabled:bg-neutral-50 disabled:opacity-70',
                (active || count > 0) && 'border-primary-300 bg-primary-50',
                locked && 'cursor-default bg-neutral-50 text-neutral-600',
                className
            )}
            {...props}
        >
            <span className="truncate">{label}</span>
            {count > 0 && (
                <span className="flex h-5 min-w-5 shrink-0 items-center justify-center rounded-full bg-primary-100 px-1.5 text-caption font-semibold tabular-nums text-primary-700">
                    {count}
                </span>
            )}
            {locked ? (
                <Lock aria-hidden className="size-3.5 shrink-0 text-neutral-500" weight="fill" />
            ) : (
                <CaretDown
                    aria-hidden
                    className="size-3.5 shrink-0 text-neutral-500"
                    weight="bold"
                />
            )}
        </button>
    )
);
FilterTrigger.displayName = 'FilterTrigger';
