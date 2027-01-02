import { cn } from '@/lib/utils';
import { BarRow } from '@/components/design-system/bar-row';
import type { MeterTone } from '@/components/design-system/meter';

/** Ranked bars: the label and the money on one line, the bar under it, so no name is cut short. */
export function BarList({
    rows,
    formatValue,
    emptyText,
}: {
    rows: { key: string; label: string; value: number; detail?: string; tone?: MeterTone }[];
    formatValue: (v: number) => string;
    emptyText: string;
}) {
    const max = Math.max(0, ...rows.map((r) => r.value));
    const total = rows.reduce((s, r) => s + r.value, 0);
    if (rows.length === 0 || total <= 0) {
        return <p className="py-8 text-center text-body text-neutral-500">{emptyText}</p>;
    }
    return (
        <div className="flex flex-col gap-1">
            {rows.map((r) => (
                <BarRow
                    key={r.key}
                    stacked
                    label={r.label}
                    value={r.value}
                    max={max}
                    display={formatValue(r.value)}
                    hint={[r.detail, `${Math.round((r.value / total) * 100)}%`]
                        .filter(Boolean)
                        .join(' · ')}
                    tone={r.tone}
                />
            ))}
        </div>
    );
}

/** What each part of a fee is drawn in, on the bar and in its legend. */
export const FEE_PART = {
    collected: 'bg-mark',
    overdue: 'bg-danger-500',
    toCome: 'bg-primary-200',
} as const;

/**
 * One bar split into segments (collected / overdue / still to come). Each segment's width is
 * its share of the whole.
 */
export function SegmentBar({
    segments,
    className,
}: {
    segments: { key: string; value: number; className: string }[];
    className?: string;
}) {
    const total = segments.reduce((s, x) => s + Math.max(0, x.value), 0);
    return (
        <div
            className={cn(
                'flex h-2 gap-0.5 overflow-hidden rounded-full bg-neutral-100',
                className
            )}
        >
            {total > 0 &&
                segments
                    .filter((s) => s.value > 0)
                    .map((s) => (
                        <div
                            key={s.key}
                            className={cn('h-full', s.className)}
                            style={{ width: `${(s.value / total) * 100}%` }} // design-lint-ignore: the share is data
                        />
                    ))}
        </div>
    );
}
