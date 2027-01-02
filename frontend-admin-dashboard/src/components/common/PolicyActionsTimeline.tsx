import { useMemo } from 'react';
import type { PolicyAction } from '@/types/membership-expiry';
import { codeToWords, formatDate } from '@/lib/formatters';
import { cn } from '@/lib/utils';

interface PolicyActionsTimelineProps {
    actions: PolicyAction[];
    className?: string;
    compact?: boolean;
}

const formatDaysLabel = (days: number): string => {
    if (days === 0) return 'On expiry';
    if (days < 0) return `${Math.abs(days)} day${Math.abs(days) > 1 ? 's' : ''} before`;
    return `${days} day${days > 1 ? 's' : ''} after`;
};

export function PolicyActionsTimeline({ actions, className, compact = false }: PolicyActionsTimelineProps) {
    // Sort actions by days_past_or_before_expiry
    const sortedActions = useMemo(() => {
        return [...actions].sort((a, b) => a.days_past_or_before_expiry - b.days_past_or_before_expiry);
    }, [actions]);

    if (!sortedActions.length) {
        return null;
    }

    return (
        <ol className={cn('relative', className)}>
            {sortedActions.map((action, index) => (
                <li key={index} className="relative flex gap-3">
                    {index < sortedActions.length - 1 && (
                        <span
                            aria-hidden
                            className="absolute start-1 top-3 h-full w-px bg-neutral-200"
                        />
                    )}
                    <span
                        aria-hidden
                        className={cn(
                            'relative mt-1.5 size-2 shrink-0 rounded-full',
                            action.action_type === 'FINAL_EXPIRY' ? 'bg-danger-500' : 'bg-neutral-400'
                        )}
                    />
                    <div className={cn('min-w-0 flex-1', compact ? 'pb-2' : 'pb-4')}>
                        <div className="flex flex-wrap items-baseline gap-x-2 text-caption">
                            <span className="font-medium text-neutral-900">
                                {codeToWords(action.action_type)}
                            </span>
                            <span className="text-neutral-600">
                                {formatDaysLabel(action.days_past_or_before_expiry)}
                            </span>
                        </div>
                        {action.scheduled_date && !compact && (
                            <div className="mt-1 text-caption text-neutral-600">
                                {formatDate(action.scheduled_date)}
                            </div>
                        )}
                        {action.description && !compact && (
                            <div className="mt-0.5 text-caption text-neutral-600">
                                {action.description}
                            </div>
                        )}
                    </div>
                </li>
            ))}
        </ol>
    );
}

export default PolicyActionsTimeline;
