import type { ReactNode } from 'react';
import { cn } from '@/lib/utils';
import { formatNumber } from '@/lib/formatters';
import { HrefLink } from './href-link';
import { Meter, type MeterTone } from './meter';

export interface BarRowProps {
    label: ReactNode;
    value: number;
    /** The biggest value in the list, or the total the row is a share of. */
    max: number;
    /** What is printed at the end of the row. The value itself when left out. */
    display?: ReactNode;
    /** A few grey words beside the number: "2 joined". */
    hint?: ReactNode;
    tone?: MeterTone;
    /** A colour the institute chose for this thing. */
    color?: string | null;
    /** How much of the value came to something. See Meter. */
    part?: number;
    /** Label and number over the bar, for long names; otherwise all on one line. */
    stacked?: boolean;
    href?: string;
    onClick?: () => void;
    className?: string;
}

/** One row of "who or what has how much": a name, a bar, a number. */
export function BarRow({
    label,
    value,
    max,
    display,
    hint,
    tone,
    color,
    part,
    stacked = false,
    href,
    onClick,
    className,
}: BarRowProps) {
    const name = (
        <span
            className="min-w-0 truncate text-body text-neutral-800"
            title={typeof label === 'string' ? label : undefined}
        >
            {label}
        </span>
    );
    const number = (
        <span className="flex shrink-0 items-baseline justify-end gap-1.5 whitespace-nowrap">
            {hint && <span className="text-caption text-neutral-500">{hint}</span>}
            <span className="text-body font-semibold tabular-nums text-neutral-900">
                {display ?? formatNumber(value)}
            </span>
        </span>
    );
    // Words beside the number, and phones, need a wider last column.
    const wide = Boolean(hint) || display !== undefined;
    const bar = <Meter value={value} max={max} tone={tone} color={color} part={part} />;
    const look = cn(
        stacked
            ? 'flex w-full flex-col gap-1.5 py-1.5 text-start'
            : 'grid w-full grid-cols-12 items-center gap-3 py-1.5 text-start',
        (href || onClick) &&
            '-mx-2 w-auto rounded-md px-2 transition-colors hover:bg-neutral-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
        className
    );
    const body = stacked ? (
        <>
            <span className="flex items-baseline justify-between gap-3">
                {name}
                {number}
            </span>
            {bar}
        </>
    ) : (
        <>
            <span className={cn('flex min-w-0', wide ? 'col-span-4 sm:col-span-5' : 'col-span-5')}>
                {name}
            </span>
            <span className={wide ? 'col-span-4' : 'col-span-4 sm:col-span-5'}>{bar}</span>
            <span
                className={cn(
                    'flex justify-end',
                    wide ? 'col-span-4 sm:col-span-3' : 'col-span-3 sm:col-span-2'
                )}
            >
                {number}
            </span>
        </>
    );
    if (href) {
        return (
            <HrefLink href={href} className={look}>
                {body}
            </HrefLink>
        );
    }
    if (onClick) {
        return (
            <button type="button" onClick={onClick} className={look}>
                {body}
            </button>
        );
    }
    return <div className={look}>{body}</div>;
}
