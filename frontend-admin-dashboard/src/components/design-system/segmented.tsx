import type { ReactNode } from 'react';
import type { Icon } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';

/** `null` and `undefined` are allowed for choices such as "All" or "As it was". */
type SegmentedValue = string | number | null | undefined;

export interface SegmentedOption<T extends SegmentedValue> {
    value: T;
    /** Leave out for an icon-only button, and give `title` instead. */
    label?: ReactNode;
    icon?: Icon;
    /** How many things are behind this choice. */
    count?: number | string | null;
    /** Read out, and shown on hover, for an icon-only button. */
    title?: string;
    disabled?: boolean;
}

interface SegmentedProps<T extends SegmentedValue> {
    options: readonly SegmentedOption<T>[];
    /** Leave empty when nothing is picked yet. */
    value: T | null | undefined;
    onChange: (value: T) => void;
    /** What is being chosen, for screen readers: "Period", "View". */
    label?: string;
    /** The id of the text that already names the choice, instead of `label`. */
    labelledBy?: string;
    /** The buttons switch between parts of the page, like tabs, rather than setting a value. */
    asTabs?: boolean;
    /** The buttons are one answer in a form, like radio buttons. */
    asRadio?: boolean;
    size?: 'default' | 'small';
    className?: string;
}

/**
 * Pick one of a few: a period, a view, a kind. The same grey track with a white button as
 * `Tabs`. Never paint the picked one in the institute's colour: that colour means "do this".
 */
export function Segmented<T extends SegmentedValue>({
    options,
    value,
    onChange,
    label,
    labelledBy,
    asTabs = false,
    asRadio = false,
    size = 'default',
    className,
}: SegmentedProps<T>) {
    return (
        <div
            role={asTabs ? 'tablist' : asRadio ? 'radiogroup' : 'group'}
            aria-label={label}
            aria-labelledby={labelledBy}
            className={cn(
                'inline-flex w-fit max-w-full flex-wrap items-center gap-0.5 rounded-lg bg-neutral-100',
                size === 'small' ? 'p-0.5' : 'p-1',
                className
            )}
        >
            {options.map((option) => {
                const picked = option.value === value;
                const OptionIcon = option.icon;
                return (
                    <button
                        key={String(option.value)}
                        type="button"
                        role={asTabs ? 'tab' : asRadio ? 'radio' : undefined}
                        aria-selected={asTabs ? picked : undefined}
                        aria-checked={asRadio ? picked : undefined}
                        aria-pressed={asTabs || asRadio ? undefined : picked}
                        aria-label={option.label ? undefined : option.title}
                        title={option.title}
                        disabled={option.disabled}
                        onClick={() => onChange(option.value)}
                        className={cn(
                            'inline-flex h-7 items-center justify-center gap-1.5 whitespace-nowrap rounded-md text-body font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring disabled:pointer-events-none disabled:opacity-50',
                            option.label ? 'px-3' : 'w-8',
                            picked
                                ? 'bg-card text-neutral-900 shadow-button'
                                : 'text-neutral-600 hover:text-neutral-900'
                        )}
                    >
                        {OptionIcon && <OptionIcon size={16} className="shrink-0" />}
                        {option.label}
                        {option.count !== undefined && option.count !== null && (
                            <span
                                className={cn(
                                    'text-caption font-medium tabular-nums',
                                    picked ? 'text-neutral-600' : 'text-neutral-500'
                                )}
                            >
                                {option.count}
                            </span>
                        )}
                    </button>
                );
            })}
        </div>
    );
}
