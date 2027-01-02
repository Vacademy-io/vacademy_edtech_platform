import { Star } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { Meter } from '@/components/design-system/meter';
import { cn } from '@/lib/utils';
import type { MentorDTO } from '../-types/mentorship-types';

/**
 * A mentor's rating. Clicking opens the feedback list — the number is only useful next to what
 * learners said.
 */
export function RatingChip({ mentor, onClick }: { mentor: MentorDTO; onClick: () => void }) {
    const { t } = useTranslation('mentorshipMentorChips');
    const avg = mentor.average_rating;
    const count = mentor.rating_count ?? 0;

    // Nothing is drawn for an unrated mentor: a row of greyed "Not rated" marks is noise, and the
    // absence of a score already carries the same meaning.
    if (avg == null || count === 0) return null;
    return (
        <button
            type="button"
            onClick={onClick}
            title={t('ratingTooltip', { count })}
            className="flex shrink-0 items-center gap-1 rounded-sm text-caption tabular-nums text-neutral-700 hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
        >
            <Star size={13} weight="fill" className="text-warning-500" />
            {avg.toFixed(1)}
            <span className="text-neutral-500">({count})</span>
        </button>
    );
}

/**
 * How many students a mentor has and, when there is a limit, how much of it is used. It turns
 * amber, then red, as they fill up, so an admin sees who has room before opening the assign dialog.
 */
export function CapacityChip({ mentor }: { mentor: MentorDTO }) {
    const { t } = useTranslation('mentorshipMentorChips');
    const count = mentor.assigned_student_count ?? 0;
    const cap = mentor.max_mentees ?? null;

    if (!cap) {
        return (
            <span
                className="whitespace-nowrap text-body tabular-nums text-neutral-700"
                title={t('noCapTooltip')}
            >
                {count} {t('studentsSuffix', { count })}
            </span>
        );
    }

    const full = mentor.at_capacity ?? count >= cap;
    const nearlyFull = !full && count / cap >= 0.8;

    return (
        <span
            className="flex w-full max-w-40 flex-col gap-1.5"
            title={
                full ? t('atCapacityTooltip') : t('placesOpenTooltip', { count: cap - count, cap })
            }
        >
            <span
                className={cn(
                    'whitespace-nowrap text-body tabular-nums',
                    full ? 'text-danger-600' : nearlyFull ? 'text-warning-600' : 'text-neutral-700'
                )}
            >
                {count}/{cap}
                {full ? ` · ${t('fullSuffix')}` : ` ${t('studentsSuffix', { count })}`}
            </span>
            <Meter
                value={count}
                max={cap}
                tone={full ? 'danger' : nearlyFull ? 'warning' : 'brand'}
            />
        </span>
    );
}
