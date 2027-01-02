/**
 * "Post calendar" tab: the month's posts in date order with a month switcher and an
 * optional status filter. The month and filter live in the URL (?month=yyyy-MM&status=…).
 */
import { useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { CaretLeft, CaretRight } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { QuickViews } from '@/components/shared/crm-enhance';
import { Skeleton } from '@/components/ui/skeleton';
import { TooltipProvider } from '@/components/ui/tooltip';
import { cn } from '@/lib/utils';
import { marketingErrorMessage } from '../../-marketing/marketing-api';
import type { SocialPost } from '../../-marketing/types';
import { PostRow } from './post-row';
import {
    matchesFilter,
    shiftMonth,
    sortPostsByDate,
    STATUS_FILTERS,
    toMonthKey,
    type StatusFilter,
} from './social-utils';

const LIST =
    'divide-y divide-neutral-100 overflow-hidden rounded-xl border border-neutral-200 bg-card';

export interface PostCalendarProps {
    month: Date;
    onMonthChange: (month: Date) => void;
    filter: StatusFilter;
    onFilterChange: (filter: StatusFilter) => void;
    posts: SocialPost[] | undefined;
    isLoading: boolean;
    isFetching: boolean;
    error: unknown;
    onRetry: () => void;
    isAdmin: boolean;
    currentUserId: string;
    onEdit: (post: SocialPost) => void;
}

export function PostCalendar({
    month,
    onMonthChange,
    filter,
    onFilterChange,
    posts,
    isLoading,
    isFetching,
    error,
    onRetry,
    isAdmin,
    currentUserId,
    onEdit,
}: PostCalendarProps) {
    const { t, i18n } = useTranslation('marketingSocial');
    const [expandedId, setExpandedId] = useState<string | null>(null);

    const monthLabel = useMemo(
        () =>
            new Intl.DateTimeFormat(i18n.language, { month: 'long', year: 'numeric' }).format(
                month
            ),
        [i18n.language, month]
    );
    const isCurrentMonth = toMonthKey(month) === toMonthKey(new Date());

    const counts = useMemo(() => {
        const result = {} as Record<StatusFilter, number>;
        for (const key of STATUS_FILTERS) {
            result[key] = (posts ?? []).filter((post) => matchesFilter(post, key)).length;
        }
        return result;
    }, [posts]);

    const visible = useMemo(
        () => sortPostsByDate((posts ?? []).filter((post) => matchesFilter(post, filter))),
        [posts, filter]
    );

    return (
        <div className="flex flex-col gap-4">
            <div className="flex flex-wrap items-center gap-1">
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="medium"
                    layoutVariant="icon"
                    onClick={() => onMonthChange(shiftMonth(month, -1))}
                    aria-label={t('calendar.prevMonth')}
                >
                    <CaretLeft size={16} className="rtl:-scale-x-100" />
                </MyButton>
                <p className="min-w-36 text-center text-title text-neutral-900" aria-live="polite">
                    {monthLabel}
                </p>
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="medium"
                    layoutVariant="icon"
                    onClick={() => onMonthChange(shiftMonth(month, 1))}
                    aria-label={t('calendar.nextMonth')}
                >
                    <CaretRight size={16} className="rtl:-scale-x-100" />
                </MyButton>
                {!isCurrentMonth && (
                    <MyButton
                        type="button"
                        buttonType="text"
                        scale="medium"
                        onClick={() => onMonthChange(new Date())}
                    >
                        {t('calendar.today')}
                    </MyButton>
                )}
            </div>

            <div role="group" aria-label={t('calendar.filterLabel')}>
                <QuickViews
                    look="tabs"
                    views={STATUS_FILTERS.map((key) => ({
                        key,
                        label: t(`calendar.filters.${key}`),
                        count: posts ? counts[key] : undefined,
                        tone:
                            key === 'FAILED'
                                ? 'danger'
                                : key === 'NEEDS_APPROVAL'
                                  ? 'warning'
                                  : 'neutral',
                        active: key === filter,
                        onSelect: () => onFilterChange(key),
                    }))}
                />
            </div>

            {isLoading && (
                <ul className={LIST} aria-busy="true" aria-label={t('calendar.loading')}>
                    {[0, 1, 2, 3].map((i) => (
                        <li key={i} className="flex items-center gap-3 px-4 py-3">
                            <Skeleton className="h-12 w-10 rounded-md" />
                            <div className="flex flex-1 flex-col gap-2">
                                <Skeleton className="h-4 w-1/2" />
                                <Skeleton className="h-3 w-1/3" />
                            </div>
                            <Skeleton className="h-5 w-20 rounded-full" />
                        </li>
                    ))}
                </ul>
            )}

            {!isLoading && !!error && !posts && (
                <ErrorState
                    message={marketingErrorMessage(error, t('calendar.loadFailed'))}
                    onRetry={onRetry}
                />
            )}

            {!isLoading && posts && visible.length === 0 && (
                <EmptyState
                    title={
                        filter === 'ALL'
                            ? t('calendar.empty.title', { month: monthLabel })
                            : t('calendar.empty.filteredTitle', {
                                  status: t(`calendar.filters.${filter}`),
                              })
                    }
                    description={filter === 'ALL' ? t('calendar.empty.body') : undefined}
                    action={
                        filter === 'ALL' ? undefined : (
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                scale="small"
                                onClick={() => onFilterChange('ALL')}
                            >
                                {t('calendar.empty.showAll')}
                            </MyButton>
                        )
                    }
                />
            )}

            {!isLoading && visible.length > 0 && (
                <TooltipProvider delayDuration={150}>
                    <ul className={cn(LIST, 'transition-opacity', isFetching && 'opacity-70')}>
                        {visible.map((post) => (
                            <PostRow
                                key={post.id}
                                post={post}
                                isAdmin={isAdmin}
                                currentUserId={currentUserId}
                                expanded={expandedId === post.id}
                                onToggle={() =>
                                    setExpandedId((current) =>
                                        current === post.id ? null : post.id
                                    )
                                }
                                onEdit={onEdit}
                            />
                        ))}
                    </ul>
                </TooltipProvider>
            )}
        </div>
    );
}
