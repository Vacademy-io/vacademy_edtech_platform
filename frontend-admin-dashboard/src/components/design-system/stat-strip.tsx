import { createContext, useContext, useMemo, type ReactNode } from 'react';
import { ArrowDown, ArrowUp } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { Skeleton } from '@/components/ui/skeleton';
import { formatNumber } from '@/lib/formatters';
import { HrefLink } from './href-link';
import { InfoTip } from './info-tip';
import { useJoined } from './joined-context';
import { Sparkline } from './sparkline';

const COLUMNS = {
    1: 'grid-cols-1',
    2: 'grid-cols-2',
    3: 'grid-cols-1 sm:grid-cols-3',
    4: 'grid-cols-2 lg:grid-cols-4',
    5: 'grid-cols-2 md:grid-cols-3 xl:grid-cols-5',
    6: 'grid-cols-2 md:grid-cols-3 xl:grid-cols-6',
} as const;

export type StatColumns = keyof typeof COLUMNS;

/** The column count for a list of numbers whose length is only known at run time. */
export const statColumns = (count: number): StatColumns => {
    if (count <= 6) return Math.max(1, count) as StatColumns;
    // Seven or eight read best as two rows of four; more than that, rows of six.
    return count <= 8 ? 4 : 6;
};

const StripContext = createContext({ compact: false, joined: false });

/**
 * The numbers at the top of a page. One surface divided by hairlines, not a row of separate
 * cards: the figures are read against each other, so they sit on the same line.
 */
export function StatStrip({
    columns = 4,
    compact = false,
    joined: joinedProp,
    className,
    children,
}: {
    columns?: StatColumns;
    /** Smaller numbers and less space: on a detail page, in a side panel, or as filters. */
    compact?: boolean;
    /** Sits inside a card: no border of its own. Known by itself in `<SectionCard flush>`. */
    joined?: boolean;
    className?: string;
    children: ReactNode;
}) {
    const insideCard = useJoined();
    const joined = joinedProp ?? insideCard;
    const context = useMemo(() => ({ compact, joined }), [compact, joined]);
    return (
        <StripContext.Provider value={context}>
            <div
                className={cn(
                    'grid gap-px overflow-hidden bg-card',
                    !joined && 'rounded-xl border border-neutral-200',
                    COLUMNS[columns],
                    className
                )}
            >
                {children}
            </div>
        </StripContext.Provider>
    );
}

export type StatTone = 'neutral' | 'success' | 'danger' | 'warning' | 'brand';

/** Colour only where the number itself is good or bad news. Most numbers are plain ink. */
const VALUE_TONE: Record<StatTone, string> = {
    neutral: 'text-neutral-900',
    success: 'text-success-700',
    danger: 'text-danger-600',
    warning: 'text-warning-700',
    brand: 'text-primary-600',
};

export interface StatDelta {
    text: ReactNode;
    direction: 'up' | 'down' | 'flat';
    /** Whether that direction is good news. Left out, the change is plain grey. */
    good?: boolean;
    /** What it is compared with, on hover. */
    title?: string;
}

/** The change beside a number: an arrow and the figure, coloured by whether it is good news. */
export function DeltaText({ delta, className }: { delta: StatDelta; className?: string }) {
    return (
        <span
            title={delta.title}
            className={cn(
                'inline-flex items-center gap-0.5 whitespace-nowrap text-caption font-medium tabular-nums',
                delta.direction === 'flat' || delta.good === undefined
                    ? 'text-neutral-600'
                    : delta.good
                      ? 'text-success-700'
                      : 'text-danger-600',
                className
            )}
        >
            {delta.direction === 'up' && <ArrowUp size={12} weight="bold" />}
            {delta.direction === 'down' && <ArrowDown size={12} weight="bold" />}
            {delta.text}
        </span>
    );
}

/** A percentage change as a `StatDelta`; nothing to compare with, or no change, shows nothing. */
export const percentDelta = (
    percent: number | null | undefined,
    options: { lowerIsBetter?: boolean; title?: string } = {}
): StatDelta | undefined => {
    if (!percent) return undefined;
    const size = Math.abs(percent);
    const text = `${size >= 10 || Number.isInteger(size) ? Math.round(size) : size.toFixed(1)}%`;
    const up = percent > 0;
    return {
        text,
        direction: up ? 'up' : 'down',
        good: options.lowerIsBetter ? !up : up,
        title: options.title,
    };
};

export interface StatProps {
    label: ReactNode;
    /** A plain number is written the way the person's language writes it; nothing is a dash. */
    value: ReactNode;
    /** A few words under the number: what it is out of, or what it is compared with. */
    hint?: ReactNode;
    /** Change against the earlier period. */
    delta?: StatDelta;
    /** Explains how the number is counted, in a tooltip beside the label. */
    info?: ReactNode;
    /** Leave it out unless the number is good or bad news. A zero is never coloured. */
    tone?: StatTone;
    loading?: boolean;
    /** The days behind the number, oldest first, drawn as a small line. */
    trend?: ReadonlyArray<number | null>;
    /** Opens the list this number counts ("path?query"). */
    href?: string;
    /** Makes the whole cell a button, e.g. to filter the list below by it. */
    onClick?: () => void;
    /** This number is the filter in use. */
    active?: boolean;
    className?: string;
    'data-testid'?: string;
    children?: ReactNode;
}

/** The strip while its numbers are on their way: the same height, so the page does not jump. */
export const StatStripSkeleton = ({
    count = 4,
    compact,
    className,
}: {
    count?: number;
    compact?: boolean;
    className?: string;
}) => (
    <StatStrip columns={statColumns(count)} compact={compact} className={className}>
        {Array.from({ length: count }, (_, i) => (
            <Stat key={i} label={<Skeleton className="h-3.5 w-20" />} value="" loading />
        ))}
    </StatStrip>
);

const isZero = (value: ReactNode) => value === 0 || value === '0' || value === '0%';

/** One number in a `StatStrip`. */
export function Stat({
    label,
    value,
    hint,
    delta,
    info,
    tone = 'neutral',
    loading = false,
    trend,
    href,
    onClick,
    active = false,
    className,
    'data-testid': testId,
    children,
}: StatProps) {
    const { compact, joined } = useContext(StripContext);
    const body = (
        <>
            <span className="flex min-w-0 items-center gap-1 self-start text-caption text-neutral-600">
                <span className="min-w-0 text-pretty">{label}</span>
                {info && <InfoTip text={info} />}
            </span>
            <span className="flex min-w-0 flex-col">
                <span className="flex min-w-0 items-end justify-between gap-3">
                    <span className="flex min-w-0 flex-col">
                        {loading ? (
                            <Skeleton className={cn('mt-1.5 w-20', compact ? 'h-5' : 'h-7')} />
                        ) : (
                            <span className="mt-0.5 flex flex-wrap items-baseline gap-x-2">
                                <span
                                    className={cn(
                                        'break-words',
                                        compact ? 'text-h3' : 'text-h2',
                                        VALUE_TONE[isZero(value) ? 'neutral' : tone]
                                    )}
                                >
                                    {typeof value === 'number' ? formatNumber(value) : value ?? '—'}
                                </span>
                                {delta && <DeltaText delta={delta} />}
                            </span>
                        )}
                        {hint && !loading && (
                            <span className="mt-0.5 text-pretty text-caption text-neutral-500">
                                {hint}
                            </span>
                        )}
                    </span>
                    {trend && !loading && <Sparkline values={trend} className="mb-1" />}
                </span>
                {children}
            </span>
        </>
    );
    const cell = cn(
        // Label and number take the strip's own two rows, so the numbers stay on one line when one
        // label wraps.
        'relative row-span-2 grid min-w-0 grid-cols-1 grid-rows-subgrid bg-card text-start shadow-line',
        compact ? 'px-4 py-2.5' : 'px-4 py-3.5 md:px-5',
        // Under a card's title the first number starts where the title starts.
        compact && joined && 'md:px-5',
        className
    );
    const pressable =
        'transition-colors hover:bg-neutral-50 focus-visible:z-10 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring';
    const activeLook = active && 'bg-primary-50 hover:bg-primary-50';
    const activeMark = active && (
        <span aria-hidden className="absolute inset-x-0 bottom-0 h-0.5 bg-primary-500" />
    );

    if (href) {
        return (
            <HrefLink href={href} className={cn(cell, pressable, activeLook)}>
                {body}
                {activeMark}
            </HrefLink>
        );
    }
    if (onClick) {
        return (
            <button
                type="button"
                onClick={onClick}
                aria-pressed={active}
                data-testid={testId}
                className={cn(cell, pressable, activeLook)}
            >
                {body}
                {activeMark}
            </button>
        );
    }
    return (
        <div className={cn(cell, activeLook)} data-testid={testId}>
            {body}
            {activeMark}
        </div>
    );
}
