import type { ReactNode } from 'react';
import { cn } from '@/lib/utils';
import { HrefLink } from './href-link';

export type HighlightTone = 'success' | 'danger' | 'warning' | 'info' | 'neutral';

export interface Highlight {
    key: string;
    tone: HighlightTone;
    /** What kind of finding it is, when the title is only a name: "Best attended". */
    label?: ReactNode;
    /** The finding itself: "12 leads have not been called". */
    title: ReactNode;
    /** One line of what is behind it. */
    text?: ReactNode;
    /** The list it is about. */
    href?: string;
    /** Or what opens on this page. */
    onSelect?: () => void;
}

const STROKE: Record<HighlightTone, string> = {
    success: 'bg-success-500',
    danger: 'bg-danger-500',
    warning: 'bg-warning-500',
    info: 'bg-info-500',
    neutral: 'bg-neutral-300',
};

const COLUMNS = {
    1: 'grid-cols-1',
    2: 'grid-cols-1 sm:grid-cols-2',
    3: 'grid-cols-1 md:grid-cols-3',
    4: 'grid-cols-1 sm:grid-cols-2 xl:grid-cols-4',
} as const;

/**
 * What stands out right now, in words. The same divided surface as the numbers above it; the
 * slanted stroke carries the tone, so the text itself stays easy to read.
 */
export function Highlights({
    items,
    className,
}: {
    items: readonly Highlight[];
    className?: string;
}) {
    if (items.length === 0) return null;
    const columns = Math.min(items.length, 4) as keyof typeof COLUMNS;
    const cell = 'flex min-w-0 gap-3 bg-card px-4 py-3.5 text-start shadow-line md:px-5';
    const pressable =
        'transition-colors hover:bg-neutral-50 focus-visible:z-10 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring';
    return (
        <div
            className={cn(
                'grid gap-px overflow-hidden rounded-xl border border-neutral-200 bg-card',
                COLUMNS[columns],
                className
            )}
        >
            {items.map((item) => {
                const body = (
                    <>
                        <span
                            aria-hidden
                            className={cn(
                                'mt-0.5 h-4 w-1 shrink-0 -skew-x-12 rounded-full',
                                STROKE[item.tone]
                            )}
                        />
                        <span className="min-w-0">
                            {item.label && (
                                <span className="block text-caption text-neutral-600">
                                    {item.label}
                                </span>
                            )}
                            <span className="block text-pretty break-words text-body font-semibold text-neutral-900">
                                {item.title}
                            </span>
                            {item.text && (
                                <span className="mt-0.5 block text-pretty text-caption text-neutral-600">
                                    {item.text}
                                </span>
                            )}
                        </span>
                    </>
                );
                if (item.href) {
                    return (
                        <HrefLink key={item.key} href={item.href} className={cn(cell, pressable)}>
                            {body}
                        </HrefLink>
                    );
                }
                if (item.onSelect) {
                    return (
                        <button
                            key={item.key}
                            type="button"
                            onClick={item.onSelect}
                            className={cn(cell, pressable)}
                        >
                            {body}
                        </button>
                    );
                }
                return (
                    <div key={item.key} className={cell}>
                        {body}
                    </div>
                );
            })}
        </div>
    );
}
