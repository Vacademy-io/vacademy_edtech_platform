import { cn } from '@/lib/utils';
import type { CustomLeadStatus } from '@/hooks/use-lead-settings';
import { tierChipStyle } from '@/hooks/use-lead-tiers';

/**
 * Renders a lead's custom pipeline status (e.g. New / Interested / Converted) as a colored chip.
 * The colour is resolved from the institute's configured statuses (matched case-insensitively on key
 * or label). Falls back to a neutral chip when the value doesn't match any configured status, and
 * renders nothing when there's no status.
 */
/** A chip status; `path` ("Lost › Fees too high") marks a sub-status and becomes the tooltip. */
export type LeadStatusChipStatus = CustomLeadStatus & { path?: string };

interface LeadStatusChipProps {
    status?: string | null;
    statuses: LeadStatusChipStatus[];
    size?: 'sm' | 'md';
    /** Hide the leading colour dot (cleaner pill for dense tables). */
    hideDot?: boolean;
    className?: string;
    /** Tooltip override; defaults to the matched status's `path` when it is a sub-status. */
    title?: string;
}

const normalize = (v: string) => v.trim().toUpperCase().replace(/\s+/g, '_');

export function LeadStatusChip({
    status,
    statuses,
    size = 'sm',
    hideDot = false,
    className,
    title,
}: LeadStatusChipProps) {
    if (!status || !status.trim()) return null;

    const norm = normalize(status);
    // Key first: sub-statuses under different stages may share a label ("Other").
    const match =
        statuses.find((s) => normalize(s.key || '') === norm) ??
        statuses.find((s) => normalize(s.label || '') === norm);
    const label = match?.label ?? status;
    const color = match?.color;
    const tooltip = title ?? match?.path;
    const isSmall = size === 'sm';

    // No configured colour → neutral chip using design tokens.
    if (!color) {
        return (
            <span
                className={cn(
                    'inline-flex items-center whitespace-nowrap rounded-full bg-neutral-100 font-medium text-neutral-700',
                    isSmall ? 'px-2 py-0.5 text-caption' : 'px-2 py-0.5 text-sm',
                    className
                )}
                title={tooltip}
            >
                {label}
            </span>
        );
    }

    return (
        <span
            className={cn(
                'inline-flex items-center gap-1.5 whitespace-nowrap rounded-full font-medium',
                isSmall ? 'px-2 py-0.5 text-caption' : 'px-2 py-0.5 text-sm',
                className
            )}
            // Inline style: status colour is arbitrary user-picked hex with no design-token equivalent.
            style={tierChipStyle(color)}
            title={tooltip}
        >
            {!hideDot && (
                <span className="size-1.5 rounded-full" style={{ backgroundColor: color }} />
            )}
            {label}
        </span>
    );
}
