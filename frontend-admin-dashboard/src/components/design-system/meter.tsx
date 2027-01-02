import { cn } from '@/lib/utils';

export type MeterTone = 'brand' | 'success' | 'warning' | 'danger' | 'info' | 'neutral';

const FILL: Record<MeterTone, string> = {
    brand: 'bg-mark',
    success: 'bg-success-500',
    warning: 'bg-warning-500',
    danger: 'bg-danger-500',
    info: 'bg-info-500',
    neutral: 'bg-neutral-400',
};

/**
 * A thin bar for "how much of it": a share, or one row against the biggest in the list. A row
 * that is not zero always shows a little, so it never looks empty.
 */
export function Meter({
    value,
    max = 100,
    tone = 'brand',
    color,
    part,
    label,
    className,
}: {
    value: number;
    max?: number;
    tone?: MeterTone;
    /** A colour the institute chose for this thing (a tier, a status). Wins over `tone`. */
    color?: string | null;
    /** How much of `value` came to something (converted, checked): drawn over it in ink. */
    part?: number;
    /** For screen readers, when no number is printed beside the bar. */
    label?: string;
    className?: string;
}) {
    const share = (n: number) => {
        if (max <= 0 || n <= 0) return 0;
        return Math.max(2, Math.min(100, (n / max) * 100));
    };
    return (
        <span
            role={label ? 'meter' : undefined}
            aria-label={label}
            aria-valuenow={label ? value : undefined}
            aria-valuemin={label ? 0 : undefined}
            aria-valuemax={label ? max : undefined}
            aria-hidden={label ? undefined : true}
            className={cn(
                'relative block h-1.5 w-full overflow-hidden rounded-full bg-neutral-100',
                className
            )}
        >
            <span
                className={cn('block h-full rounded-full', !color && FILL[tone])}
                style={{ width: `${share(value)}%`, backgroundColor: color ?? undefined }} // design-lint-ignore: the share and a tier's colour are data
            />
            {part !== undefined && (
                <span
                    className="absolute inset-y-0 start-0 rounded-full bg-neutral-900"
                    style={{ width: `${share(Math.min(part, value))}%` }} // design-lint-ignore: the share is data
                />
            )}
        </span>
    );
}
