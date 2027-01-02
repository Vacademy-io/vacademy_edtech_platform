import type { ReactNode } from 'react';
import { Meter } from '@/components/design-system/meter';
import { Stat, type StatTone } from '@/components/design-system/stat-strip';

/**
 * One number on the engagement insight screens (tracking, overview, plan card): a `Stat` that can
 * also draw how much of the group it covers.
 *
 * Tone carries meaning only. Callers pass `neutral` for a zero or a not-yet-meaningful
 * number (nothing has closed yet), so a green "0" never reads as good news.
 */

export type EngagementStatTone = 'neutral' | 'success' | 'warning' | 'danger' | 'info';

export interface EngagementStatProps {
    label: string;
    /** Pre-formatted (locale digits, "1 / 2", "67%"). */
    value: ReactNode;
    hint?: ReactNode;
    tone?: EngagementStatTone;
    /** 0–1; draws a thin bar under the value. */
    progress?: number | null;
    /** Accessible name for the bar, e.g. "50% of learners done". */
    progressLabel?: string;
    loading?: boolean;
    /** Makes the whole tile a button (e.g. a filter). */
    onClick?: () => void;
    /** For a clickable tile: whether its filter is on. */
    selected?: boolean;
    className?: string;
}

export function EngagementStat({
    label,
    value,
    hint,
    tone = 'neutral',
    progress,
    progressLabel,
    loading = false,
    onClick,
    selected,
    className,
}: EngagementStatProps) {
    const percent =
        progress == null || !Number.isFinite(progress)
            ? null
            : Math.round(Math.min(1, Math.max(0, progress)) * 100);
    const valueTone: StatTone = tone === 'info' ? 'neutral' : tone;
    return (
        <Stat
            label={label}
            value={value}
            hint={hint}
            tone={valueTone}
            loading={loading}
            onClick={onClick}
            active={selected}
            className={className}
        >
            {percent !== null && !loading && (
                <Meter
                    value={percent}
                    tone={tone === 'neutral' ? 'brand' : tone}
                    label={progressLabel ?? label}
                    className="mt-2"
                />
            )}
        </Stat>
    );
}
