import { useTranslation } from 'react-i18next';
import type { ListScope } from '@/components/shared/intakes/list-scope';
import { formatCount } from '@/lib/formatters';
import { cn } from '@/lib/utils';

/** The session of a lead list: "2027–28", or two when its leads span sessions. */
export const sessionText = (scope: ListScope | undefined): string =>
    (scope?.sessions ?? []).map((s) => s.name).join(', ');

/**
 * The courses of a lead list with how many leads asked for each: "MBA (4), BBA (2) +3 more".
 * Courses picked in the page filter come first and in bold. Past `max` the rest fold into a
 * count, with every name on hover.
 */
export function ListCourses({
    scope,
    max = 3,
    picked = [],
}: {
    scope: ListScope | undefined;
    max?: number;
    picked?: string[];
}) {
    const { t } = useTranslation('audienceManagerAudienceInvite');
    if (!scope) return null;
    if (scope.courses.length === 0) return scope.asks ? <>{t('scope.asksEachLead')}</> : null;
    const ordered = [
        ...scope.courses.filter((c) => picked.includes(c.key)),
        ...scope.courses.filter((c) => !picked.includes(c.key)),
    ];
    const shown = ordered.slice(0, max);
    const text = (c: (typeof ordered)[number]) =>
        c.people === null ? c.name : `${c.name} (${formatCount(c.people)})`;
    return (
        <span>
            {shown.map((c, i) => (
                <span
                    key={c.key}
                    className={cn(picked.includes(c.key) && 'font-semibold text-neutral-900')}
                >
                    {text(c)}
                    {i < shown.length - 1 && ', '}
                </span>
            ))}
            {ordered.length > max && (
                <>
                    {' '}
                    {/* `relative` lifts it above a card's link, so pointing at it shows the rest. */}
                    <span
                        className="relative cursor-help underline decoration-neutral-400 decoration-dotted underline-offset-2"
                        title={ordered.slice(max).map(text).join('\n')}
                    >
                        {t('scope.more', { count: ordered.length - max })}
                    </span>
                </>
            )}
        </span>
    );
}
