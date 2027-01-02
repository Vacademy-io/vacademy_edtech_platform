import type { ReactNode } from 'react';
import { cn } from '@/lib/utils';

/**
 * One look for every line you can pick in the menus: the panel, the settings list, recent
 * pages and the pop-out shown while the panel is closed. No team colours: where you are is
 * always a white line with the slanted stroke in the institute's own colour.
 */
export function navRowClass({
    active = false,
    within = false,
    nested = false,
}: {
    /** This page is open. */
    active?: boolean;
    /** A page inside this group is open. */
    within?: boolean;
    /** A line inside a group. */
    nested?: boolean;
} = {}) {
    return cn(
        'relative flex w-full cursor-pointer items-center gap-2.5 rounded-md pe-2 ps-3.5 text-start text-nav transition-colors',
        'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
        nested ? 'py-1' : 'py-1.5',
        active
            ? 'bg-background font-semibold text-neutral-900 shadow-sm'
            : within
              ? 'font-semibold text-neutral-900 hover:bg-neutral-200/60'
              : 'text-neutral-700 hover:bg-neutral-200/60 hover:text-neutral-900'
    );
}

/** The slanted stroke that marks the open page. */
export const NavMark = ({ className }: { className?: string }) => (
    <span
        aria-hidden
        className={cn(
            'absolute inset-y-0 start-1 my-auto h-4 w-1 -skew-x-12 rounded-full bg-primary-500',
            className
        )}
    />
);

/** A short name above a set of lines. */
export const NavSectionLabel = ({ children }: { children: ReactNode }) => (
    <div className="px-3.5 pb-1 pt-2 text-caption font-medium text-neutral-500">{children}</div>
);
