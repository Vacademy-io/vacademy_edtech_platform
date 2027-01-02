import { Meter } from '@/components/design-system/meter';
import { cn } from '@/lib/utils';

interface LeadScoreBarProps {
    score?: number | null;
    /** Hide the trailing "NN%" label (e.g. very tight cells). */
    hideValue?: boolean;
    className?: string;
}

/**
 * The lead score as a thin grey bar and its number. The tier chip next to it already says hot,
 * warm or cold in the institute's own colours, so the bar carries no colour of its own.
 */
export function LeadScoreBar({ score, hideValue = false, className }: LeadScoreBarProps) {
    if (score == null) return null;
    const clamped = Math.max(0, Math.min(100, Math.round(score)));
    return (
        <div className={cn('flex items-center gap-2', className)}>
            <Meter value={clamped} tone="neutral" className="h-1 min-w-10 flex-1" />
            {!hideValue && (
                <span className="shrink-0 text-end text-caption font-medium tabular-nums text-neutral-700">
                    {clamped}%
                </span>
            )}
        </div>
    );
}
