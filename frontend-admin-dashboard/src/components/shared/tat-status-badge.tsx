import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import { cn } from '@/lib/utils';

/**
 * Visual-only SLA indicator for a lead. Reflects the TAT / follow-up reminder stage the backend
 * scheduler has reached for the lead (no notification logic lives here). Renders nothing when the
 * lead has no active SLA flag.
 */
interface TatStatusBadgeProps {
    tatOverdue?: boolean | null;
    tatDueSoon?: boolean | null;
    followUpOverdue?: boolean | null;
    size?: 'sm' | 'md';
    className?: string;
}

export function TatStatusBadge({
    tatOverdue,
    tatDueSoon,
    followUpOverdue,
    size = 'sm',
    className,
}: TatStatusBadgeProps) {
    if (tatOverdue) return <Badge tone="danger" label="TAT overdue" {...{ size, className }} />;
    if (followUpOverdue)
        return <Badge tone="danger" label="Follow-up overdue" {...{ size, className }} />;
    if (tatDueSoon) return <Badge tone="warning" label="Due soon" {...{ size, className }} />;
    return null;
}

function Badge({
    tone,
    label,
    size,
    className,
}: {
    tone: StatusTone;
    label: string;
    size: 'sm' | 'md';
    className?: string;
}) {
    return (
        <StatusPill
            tone={tone}
            dot={false}
            className={cn('whitespace-nowrap', size === 'md' && 'px-3 py-1 text-body', className)}
        >
            {label}
        </StatusPill>
    );
}
