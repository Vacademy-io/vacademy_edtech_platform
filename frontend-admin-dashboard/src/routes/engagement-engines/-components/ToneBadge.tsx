import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';

/** The state of an engine, a task or a message, in the house look for states. */
export function ToneBadge({
    label,
    tone,
    className,
}: {
    label: string;
    tone: Exclude<StatusTone, 'brand'>;
    className?: string;
}) {
    return (
        <StatusPill tone={tone} className={className}>
            {label}
        </StatusPill>
    );
}
