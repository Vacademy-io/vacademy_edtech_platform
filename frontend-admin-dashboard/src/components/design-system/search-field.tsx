import * as React from 'react';
import { useTranslation } from 'react-i18next';
import { MagnifyingGlass, X } from '@phosphor-icons/react';
import { Input } from '@/components/ui/input';
import { passwordManagerIgnoreAttrs } from '@/lib/no-autofill';
import { cn } from '@/lib/utils';

export interface SearchFieldProps
    extends Omit<React.InputHTMLAttributes<HTMLInputElement>, 'size'> {
    /** Puts a cross at the end while something is typed. */
    onClear?: () => void;
    /** What the cross says to a screen reader. "Clear search" when left out. */
    clearLabel?: string;
    /** As wide as its container: menus, dialogs, side panels. Above a list leave it out. */
    fill?: boolean;
    /** `sm` (32px) inside menus and dense panels. */
    size?: 'md' | 'sm';
    /** Shown at the end of the field, such as a spinner. */
    trailing?: React.ReactNode;
    /** For the frame around the input: a margin or its place in a row. */
    className?: string;
}

/**
 * The one search box. Above a list it is 36px high and 18rem wide, comes first in the row and is
 * followed by the filters.
 */
export const SearchField = React.forwardRef<HTMLInputElement, SearchFieldProps>(
    (
        {
            onClear,
            clearLabel,
            fill,
            size = 'md',
            trailing,
            className,
            type = 'text',
            autoComplete = 'off',
            value,
            disabled,
            ...props
        },
        ref
    ) => {
        const { t } = useTranslation('designSystem');
        const small = size === 'sm';
        const clearable = !!onClear && !!value && !disabled;
        return (
            <div className={cn('relative w-full', !fill && 'sm:w-72', className)}>
                <MagnifyingGlass
                    aria-hidden
                    className={cn(
                        'pointer-events-none absolute top-1/2 -translate-y-1/2 text-neutral-500',
                        small ? 'start-2.5 size-3.5' : 'start-3 size-4'
                    )}
                />
                <Input
                    ref={ref}
                    type={type}
                    value={value}
                    disabled={disabled}
                    autoComplete={autoComplete}
                    {...passwordManagerIgnoreAttrs}
                    className={cn(
                        'truncate [&::-webkit-search-cancel-button]:hidden',
                        small ? 'h-8 ps-8' : 'ps-9',
                        (onClear || trailing) && 'pe-9'
                    )}
                    {...props}
                />
                {(clearable || trailing) && (
                    <span className="absolute inset-y-0 end-2 flex items-center gap-1">
                        {trailing}
                        {clearable && (
                            <button
                                type="button"
                                onClick={onClear}
                                aria-label={clearLabel ?? t('search.clear')}
                                className="flex size-6 items-center justify-center rounded-sm text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-700 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                            >
                                <X aria-hidden className="size-3.5" />
                            </button>
                        )}
                    </span>
                )}
            </div>
        );
    }
);
SearchField.displayName = 'SearchField';
