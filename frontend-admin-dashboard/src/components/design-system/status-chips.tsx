import type { ReactNode } from 'react';
import { cn } from '@/lib/utils';

export type StatusType = 'SUCCESS' | 'DANGER' | 'WARNING' | 'INFO';

export type StatusTone = 'success' | 'danger' | 'warning' | 'info' | 'neutral' | 'brand';

const TONES: Record<StatusTone, { pill: string; dot: string }> = {
    success: { pill: 'bg-success-50 text-success-700', dot: 'bg-success-500' },
    danger: { pill: 'bg-danger-50 text-danger-700', dot: 'bg-danger-500' },
    warning: { pill: 'bg-warning-50 text-warning-700', dot: 'bg-warning-500' },
    info: { pill: 'bg-info-50 text-info-700', dot: 'bg-info-500' },
    neutral: { pill: 'bg-neutral-100 text-neutral-700', dot: 'bg-neutral-500' },
    brand: { pill: 'bg-primary-50 text-primary-700', dot: 'bg-primary-500' },
};

/**
 * The one look for "what state is this in": a soft tinted label with a dot in the
 * strong shade. Pick the tone by meaning; `StatusChip` and `StatusChips` map the older
 * status names onto it.
 *
 * The dot is spaced with a margin, not `gap`: the classroom TV app (Chrome 66) shares
 * this component and has no flex gap.
 */
export const StatusPill = ({
    tone = 'neutral',
    dot = true,
    className,
    children,
}: {
    tone?: StatusTone;
    dot?: boolean;
    className?: string;
    children: ReactNode;
}) => (
    <div
        className={cn(
            // rounded-xl is a full pill on one line and still tidy when the text wraps.
            'flex w-fit items-center rounded-xl px-2 py-0.5 text-caption font-medium',
            TONES[tone].pill,
            className
        )}
    >
        {dot && (
            <span
                aria-hidden
                className={cn('me-1.5 size-1.5 shrink-0 rounded-full', TONES[tone].dot)}
            />
        )}
        {children}
    </div>
);

const TONE_BY_STATUS: Record<StatusType, StatusTone> = {
    SUCCESS: 'success',
    DANGER: 'danger',
    WARNING: 'warning',
    INFO: 'neutral',
};

export const StatusChip = ({
    text,
    textSize,
    status,
    showIcon = true,
}: {
    text: string;
    textSize: string;
    status: StatusType;
    showIcon?: boolean;
}) => (
    <StatusPill tone={TONE_BY_STATUS[status]} dot={showIcon} className={textSize}>
        {text}
    </StatusPill>
);
