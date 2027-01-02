import { useTranslation } from 'react-i18next';
import { Stat, StatStrip, type StatTone } from '@/components/design-system/stat-strip';
import type { FollowUpBucket } from './follow-up-buckets';

interface FollowUpStatTilesProps {
    counts: Record<FollowUpBucket, number>;
    active: FollowUpBucket;
    onChange: (bucket: FollowUpBucket) => void;
    /** The dates the Completed number covers, in the range picker's own words ("Today"). */
    completedRange: string;
    /** Pinned by the route (?lock=bucket): the numbers still report their counts,
     *  they just stop being a way to leave the sub-tab you opened. */
    locked?: boolean;
}

/**
 * How many follow-ups are late, due today and still to come. Each number is a filter for the
 * list, and the line under it says what it counts: Completed counts the chosen dates only.
 */
export function FollowUpStatTiles({
    counts,
    active,
    onChange,
    completedRange,
    locked = false,
}: FollowUpStatTilesProps) {
    const { t } = useTranslation('audienceManagerFollowUpStatTiles');
    const cells: { bucket: FollowUpBucket; label: string; caption: string; tone?: StatTone }[] = [
        {
            bucket: 'overdue',
            label: t('tiles.overdue.label'),
            caption: t('tiles.overdue.caption'),
            tone: 'danger',
        },
        { bucket: 'today', label: t('tiles.today.label'), caption: t('tiles.today.caption') },
        {
            bucket: 'upcoming',
            label: t('tiles.upcoming.label'),
            caption: t('tiles.upcoming.caption'),
        },
        { bucket: 'all', label: t('tiles.all.label'), caption: t('tiles.all.caption') },
        {
            bucket: 'completed',
            label: t('tiles.completed.label'),
            caption: completedRange,
        },
    ];
    return (
        <StatStrip columns={5}>
            {cells.map(({ bucket, label, caption, tone }) => (
                <Stat
                    key={bucket}
                    label={label}
                    value={counts[bucket] ?? 0}
                    hint={caption}
                    tone={tone}
                    active={active === bucket}
                    onClick={locked ? undefined : () => onChange(bucket)}
                />
            ))}
        </StatStrip>
    );
}
