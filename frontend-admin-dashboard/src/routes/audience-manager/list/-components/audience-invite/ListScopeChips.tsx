import { useTranslation } from 'react-i18next';
import { CalendarBlank, GraduationCap } from '@phosphor-icons/react';
import type { ListScope } from '@/components/shared/intakes/list-scope';
import { cn } from '@/lib/utils';

const CHIP =
    'inline-flex max-w-full items-center gap-1 rounded-full border px-2 py-0.5 text-xs font-medium';

/** The session of a lead list: "2027-28", or two when its leads span sessions. */
export function ListSessionChips({ scope }: { scope: ListScope | undefined }) {
    if (!scope || scope.sessions.length === 0) return null;
    return (
        <>
            {scope.sessions.map((s) => (
                <span
                    key={s.key}
                    className={cn(CHIP, 'border-primary-100 bg-primary-50 text-primary-700')}
                >
                    <CalendarBlank className="size-3.5 shrink-0" />
                    <span className="truncate">{s.name}</span>
                </span>
            ))}
        </>
    );
}

/**
 * The courses of a lead list with how many leads asked for each: "Class 6 · 12". Courses picked
 * in the page filter come first. Past `max`, the rest fold into "+3 more" with the names on hover.
 */
export function ListCourseChips({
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
    if (scope.courses.length === 0) {
        return scope.asks ? (
            <span className="text-xs text-neutral-500">{t('scope.asksEachLead')}</span>
        ) : null;
    }
    const ordered = [
        ...scope.courses.filter((c) => picked.includes(c.key)),
        ...scope.courses.filter((c) => !picked.includes(c.key)),
    ];
    const shown = ordered.slice(0, max);
    const rest = ordered.slice(max);
    const text = (c: (typeof ordered)[number]) =>
        c.people === null ? c.name : `${c.name} · ${c.people.toLocaleString('en-IN')}`;
    return (
        <>
            {shown.map((c) => (
                <span
                    key={c.key}
                    title={text(c)}
                    className={cn(
                        CHIP,
                        picked.includes(c.key)
                            ? 'border-primary-200 bg-primary-50 text-primary-700'
                            : 'border-neutral-200 bg-neutral-50 text-neutral-700'
                    )}
                >
                    <GraduationCap className="size-3.5 shrink-0 text-neutral-400" />
                    <span className="truncate">{c.name}</span>
                    {c.people !== null && (
                        <span className="tabular-nums text-neutral-500">
                            {c.people.toLocaleString('en-IN')}
                        </span>
                    )}
                </span>
            ))}
            {rest.length > 0 && (
                <span
                    title={rest.map(text).join('\n')}
                    className={cn(CHIP, 'border-neutral-200 bg-white text-neutral-500')}
                >
                    {t('scope.more', { count: rest.length })}
                </span>
            )}
        </>
    );
}
