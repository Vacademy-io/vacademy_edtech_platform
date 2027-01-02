import { useState } from 'react';
import type { ReactNode } from 'react';
import { useNavigate } from '@tanstack/react-router';
import { ArrowRight, CaretDown, CaretUp, Play } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { Meter } from '@/components/design-system/meter';
import { formatRelative } from '@/lib/formatters';
import { useContinueTeaching } from '@/services/class-notes';
import { useContentStore } from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-stores/chapter-sidebar-store';
import type { ContinueNextItem, ContinuePlace, ContinueRecentItem } from '@/services/class-notes';
import { useWidgetView } from '../-hooks/useWidgetTelemetry';
import {
    TEACH_SLIDES_ROUTE,
    continueBatchName,
    continuePath,
    continueProgress,
    continueRowKey,
    groupContinueTeaching,
    isContinueEmpty,
    planContinueRows,
    teachDeepLink,
} from '../-utils/continue-teaching';
import type { ContinueGroups, TeachReturnTarget } from '../-utils/continue-teaching';
import { SectionCard } from '@/components/design-system/section-card';

/**
 * "Continue teaching" — the lectures this teacher taught last (with a Resume
 * button that opens Teach on the right slide for the right batch) and what
 * comes next for each batch.
 *
 * Renders NOTHING — no box, no heading, no placeholder — until the server has
 * returned at least one row, and nothing at all if the call fails. A teacher
 * or an institute that never uses Teach sees the dashboard exactly as before.
 */
export default function ContinueTeachingWidget({
    instituteId,
    returnTo = 'dashboard',
}: {
    instituteId: string;
    /** Where End class brings the teacher back to. */
    returnTo?: TeachReturnTarget;
}) {
    const { data, isSuccess } = useContinueTeaching(instituteId);
    if (!isSuccess) return null;
    const groups = groupContinueTeaching(data);
    if (isContinueEmpty(groups)) return null;
    return <ContinueTeachingCard groups={groups} returnTo={returnTo} />;
}

function ContinueTeachingCard({
    groups,
    returnTo,
}: {
    groups: ContinueGroups;
    returnTo: TeachReturnTarget;
}) {
    const { t } = useTranslation('classNotes');
    const navigate = useNavigate();
    const [expanded, setExpanded] = useState(false);
    useWidgetView('continueTeaching');

    const plan = planContinueRows(groups, expanded);
    const collapsible = planContinueRows(groups, false).hidden > 0;

    // Opens the slides page on this lecture; the page starts Teach for the batch at once.
    const open = (place: ContinuePlace) => {
        const search = teachDeepLink(place, returnTo);
        if (!search) return;
        // The slides page keeps showing the slide it last had open in a chapter
        // and only follows the link's slideId when it has none. Forget that
        // slide, so the lecture on this row is the one that opens.
        useContentStore.getState().setActiveItem(null);
        void navigate({ to: TEACH_SLIDES_ROUTE, search });
    };

    return (
        <SectionCard
            title={t('continue.heading')}
            className="mb-4"
            bodyClassName="flex flex-col gap-3"
        >
            <ul className="divide-y divide-neutral-100">
                {plan.resume.map((item) => (
                    <RecentRow
                        key={continueRowKey(item)}
                        item={item}
                        action={
                            <RowButton primary onClick={() => open(item)}>
                                <Play size={18} />
                                {t('continue.resume')}
                            </RowButton>
                        }
                    />
                ))}
                {plan.next.map((item) => (
                    <NextRow
                        key={`next-${continueRowKey(item)}`}
                        item={item}
                        action={
                            <RowButton primary onClick={() => open(item)}>
                                <ArrowRight size={18} />
                                {t('continue.start')}
                            </RowButton>
                        }
                    />
                ))}
            </ul>

            {plan.taught.length > 0 && (
                <div className="flex flex-col gap-2">
                    <h3 className="text-body font-semibold text-neutral-900">
                        {t('continue.taughtRecently')}
                    </h3>
                    <ul className="divide-y divide-neutral-100">
                        {plan.taught.map((item) => (
                            <RecentRow
                                key={continueRowKey(item)}
                                item={item}
                                finished
                                action={
                                    <RowButton onClick={() => open(item)}>
                                        {t('continue.open')}
                                    </RowButton>
                                }
                            />
                        ))}
                    </ul>
                </div>
            )}

            {collapsible && (
                <MyButton
                    buttonType="text"
                    scale="medium"
                    className="self-start sm:min-w-0"
                    aria-expanded={expanded}
                    onClick={() => setExpanded((value) => !value)}
                >
                    {expanded ? <CaretUp size={16} /> : <CaretDown size={16} />}
                    {expanded
                        ? t('continue.showLess')
                        : t('continue.showMore', { count: plan.hidden })}
                </MyButton>
            )}
        </SectionCard>
    );
}

/** Large enough to hit on a classroom smart board. */
function RowButton({
    primary,
    onClick,
    children,
}: {
    primary?: boolean;
    onClick: () => void;
    children: ReactNode;
}) {
    return (
        <MyButton
            buttonType={primary ? 'primary' : 'secondary'}
            scale="large"
            className="h-12 w-full shrink-0 sm:w-auto sm:min-w-32"
            onClick={onClick}
        >
            {children}
        </MyButton>
    );
}

function RowShell({ children, action }: { children: ReactNode; action: ReactNode }) {
    return (
        <li className="flex flex-col gap-3 py-3 first:pt-0 last:pb-0 sm:flex-row sm:items-center sm:justify-between">
            <div className="flex min-w-0 flex-1 flex-col gap-0.5">{children}</div>
            {action}
        </li>
    );
}

function RecentRow({
    item,
    finished,
    action,
}: {
    item: ContinueRecentItem;
    finished?: boolean;
    action: ReactNode;
}) {
    const { t } = useTranslation('classNotes');
    const progress = continueProgress(item);
    const page = progress.unit === 'page';
    const where =
        progress.total !== null
            ? t(page ? 'continue.pageOf' : 'continue.slideOf', {
                  current: progress.current,
                  total: progress.total,
              })
            : t(page ? 'continue.page' : 'continue.slide', { current: progress.current });
    const when = item.last_taught_at ? formatRelative(item.last_taught_at) : '';
    const path = continuePath(item);

    return (
        <RowShell action={action}>
            <p className="break-words text-body font-semibold text-neutral-900">
                {item.slide_title || t('log.untitled')}
                <span className="font-normal text-neutral-600">
                    {' — '}
                    {continueBatchName(item)}
                </span>
            </p>
            <p className="text-caption text-neutral-600">
                {[finished ? t('continue.finished') : where, when].filter(Boolean).join(' · ')}
            </p>
            {!finished && progress.percent !== null && (
                <Meter value={progress.percent} label={where} className="my-1 sm:max-w-xs" />
            )}
            {path && <p className="truncate text-caption text-neutral-500">{path}</p>}
        </RowShell>
    );
}

function NextRow({ item, action }: { item: ContinueNextItem; action: ReactNode }) {
    const { t } = useTranslation('classNotes');
    const path = continuePath(item);
    return (
        <RowShell action={action}>
            <p className="break-words text-body font-semibold text-neutral-900">
                {t('continue.nextFor', {
                    batch: continueBatchName(item),
                    title: item.slide_title || t('log.untitled'),
                })}
            </p>
            {item.after_slide_title && (
                <p className="text-caption text-neutral-600">
                    {t('continue.after', { title: item.after_slide_title })}
                </p>
            )}
            {path && <p className="truncate text-caption text-neutral-500">{path}</p>}
        </RowShell>
    );
}
