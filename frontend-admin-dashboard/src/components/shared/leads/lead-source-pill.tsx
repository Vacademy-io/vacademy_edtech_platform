import { cn } from '@/lib/utils';

/** Where a lead came from (its list, its channel, an ad tag): plain words, cut to the column. */
export function LeadSourcePill({
    label,
    className,
}: {
    label?: string | null;
    className?: string;
}) {
    if (!label || label === '-') return <span className="text-body text-neutral-400">—</span>;
    return (
        <span className={cn('line-clamp-2 text-body text-neutral-700', className)} title={label}>
            {label}
        </span>
    );
}
