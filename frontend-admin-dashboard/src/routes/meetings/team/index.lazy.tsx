import { useEffect, useMemo, useState } from 'react';
import { MeetingsWeekCounts } from '../-components/MeetingsWeekCounts';
import { createLazyFileRoute } from '@tanstack/react-router';
import { addWeeks } from 'date-fns';
import { useTranslation } from 'react-i18next';
import { CaretDown, Check } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { MyButton } from '@/components/design-system/button';
import {
    Command,
    CommandEmpty,
    CommandGroup,
    CommandInput,
    CommandItem,
    CommandList,
} from '@/components/ui/command';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { Skeleton } from '@/components/ui/skeleton';
import { BarRow } from '@/components/design-system/bar-row';
import { Highlights, type Highlight } from '@/components/design-system/highlights';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { getInstituteId } from '@/constants/helper';
import { useMeetingsScope, useTeamCalendar } from '../-hooks/use-meetings';
import { toIsoWithOffset } from '../-utils/meetings-utils';
import { MeetingsList } from '../-components/meetings-list';
import { WeekNavigator, weekBoundsFor } from '../-components/week-navigator';
import {
    ActiveFilterChip,
    MEETING_STATUS_KEY,
    MeetingsPageHeader,
    SideCard,
    bookedMinutes,
    splitMinutes,
} from '../-components/meetings-page-parts';
import { EmptyState } from '@/components/design-system/empty-state';

export const Route = createLazyFileRoute('/meetings/team/')({
    component: TeamMeetingsRoute,
});

const ALL_HOSTS_VALUE = '__ALL_HOSTS__';
const MAX_HOST_BARS = 8;

function TeamMeetingsRoute() {
    return (
        <LayoutContainer>
            <TeamMeetingsPage />
        </LayoutContainer>
    );
}

function TeamMeetingsPage() {
    const { t } = useTranslation('meetingsTeamIndexLazy');
    const { t: tStatus } = useTranslation('meetingsMeetingsList');
    const { setNavHeading } = useNavHeadingStore();
    useEffect(() => {
        setNavHeading(t('navHeading'));
    }, [setNavHeading, t]);

    const instituteId = getInstituteId();
    const [weekAnchor, setWeekAnchor] = useState(() => new Date());
    const [hostFilter, setHostFilter] = useState(ALL_HOSTS_VALUE);
    // Status quick-view filter — client-side on the week already loaded.
    const [statusFilter, setStatusFilter] = useState<string | null>(null);
    const { start } = weekBoundsFor(weekAnchor);

    // Host options derive from the visible week's bookings — a filter carried
    // across navigation could point at a host with no rows and strand the page.
    const handleWeekChange = (anchor: Date) => {
        setWeekAnchor(anchor);
        setHostFilter(ALL_HOSTS_VALUE);
    };

    const { data: scope, isLoading: scopeLoading, error: scopeError } = useMeetingsScope(instituteId);
    const canViewTeam = !!scope && (scope.is_admin || scope.is_team_manager);

    // Exact local week window as ISO offset datetimes: start = local week
    // start 00:00, end = exclusive next week start 00:00.
    const {
        data: bookings,
        isLoading,
        error,
    } = useTeamCalendar(
        instituteId,
        toIsoWithOffset(start),
        toIsoWithOffset(addWeeks(start, 1)),
        canViewTeam
    );

    // Host filter options built from the distinct hosts in the current result.
    const hostOptions = useMemo(() => {
        const byId = new Map<string, string>();
        for (const booking of bookings ?? []) {
            if (booking.host_user_id) {
                byId.set(booking.host_user_id, booking.host_name || t('unknownHost'));
            }
        }
        return [...byId.entries()].map(([id, name]) => ({ id, name }));
    }, [bookings, t]);

    const filteredBookings = useMemo(() => {
        const all = bookings ?? [];
        if (hostFilter === ALL_HOSTS_VALUE) return all;
        return all.filter((booking) => booking.host_user_id === hostFilter);
    }, [bookings, hostFilter]);

    // Status filter applies on top of the host filter, to the list only.
    const listBookings = useMemo(
        () =>
            statusFilter
                ? filteredBookings.filter((booking) => booking.status === statusFilter)
                : filteredBookings,
        [filteredBookings, statusFilter]
    );

    // Meetings per host this week (all hosts — the breakdown ignores the host filter).
    const hostCounts = useMemo(() => {
        const counts = new Map<string, number>();
        for (const booking of bookings ?? []) {
            if (booking.host_user_id) {
                counts.set(booking.host_user_id, (counts.get(booking.host_user_id) ?? 0) + 1);
            }
        }
        return counts;
    }, [bookings]);

    if (scopeLoading) {
        return (
            <div className="flex min-h-60 items-center justify-center">
                <DashboardLoader />
            </div>
        );
    }

    if (!scopeError && !canViewTeam) {
        return (
            <EmptyState
                title={t('noTeamTitle')}
                description={t('noTeamDescription')}
            />
        );
    }

    const failed = !!(scopeError ?? error);
    const pendingCount = filteredBookings.filter((b) => b.status === 'PENDING').length;
    const noShowCount = filteredBookings.filter((b) => b.status === 'NO_SHOW').length;
    const { hours, minutes } = splitMinutes(bookedMinutes(filteredBookings));
    const timeOnCalls =
        hours === 0
            ? minutes === 0
                ? undefined
                : t('durationMinutes', { minutes })
            : minutes === 0
              ? t('durationHours', { hours })
              : t('durationHoursMinutes', { hours, minutes });

    const hostRows = hostOptions
        .map((host) => ({ ...host, count: hostCounts.get(host.id) ?? 0 }))
        .sort((a, b) => b.count - a.count);
    const maxHostCount = Math.max(1, ...hostRows.map((row) => row.count));

    const statusFilterLabel = statusFilter
        ? tStatus(MEETING_STATUS_KEY[statusFilter] ?? statusFilter, statusFilter)
        : '';
    // The week has meetings, just none with the chosen status.
    const filteredOut = !!statusFilter && filteredBookings.length > 0 && listBookings.length === 0;

    const attention: Highlight[] = [];
    if (pendingCount > 0) {
        attention.push({
            key: 'pending',
            tone: 'warning',
            title: t('attention.pendingTitle', { count: pendingCount }),
            text: t('attention.pendingText'),
            onSelect: () => setStatusFilter('PENDING'),
        });
    }
    if (noShowCount > 0) {
        attention.push({
            key: 'noShow',
            tone: 'danger',
            title: t('attention.noShowTitle', { count: noShowCount }),
            text: t('attention.noShowText'),
            onSelect: () => setStatusFilter('NO_SHOW'),
        });
    }

    // An empty week needs one message, so the side card stands only beside meetings.
    const showHosts = !failed && (isLoading || hostRows.length > 0);
    const teamSize = scope && !scope.is_admin ? scope.team_user_ids.length : 0;

    return (
        <div className="flex w-full flex-col gap-5">
            <MeetingsPageHeader
                title={t('heading')}
                subtitle={t('subtitle')}
                badge={
                    teamSize > 0 ? (
                        <span className="text-body text-neutral-500">
                            {t('teamBadge', { count: teamSize })}
                        </span>
                    ) : undefined
                }
            />

            <MeetingsWeekCounts
                bookings={canViewTeam ? filteredBookings : undefined}
                active={statusFilter}
                onSelect={(next) => setStatusFilter((prev) => (prev === next ? null : next))}
                timeOnCalls={timeOnCalls}
            />

            {!failed && !isLoading && <Highlights items={attention} />}

            <div className="flex flex-wrap items-center gap-x-3 gap-y-2">
                <WeekNavigator weekStart={start} onChange={handleWeekChange} />
                {hostOptions.length > 1 && (
                    <HostFilter
                        options={hostOptions}
                        value={hostFilter}
                        onChange={setHostFilter}
                    />
                )}
                {statusFilter && (
                    <ActiveFilterChip
                        label={t('showingStatus', { status: statusFilterLabel })}
                        clearLabel={t('clearFilter')}
                        onClear={() => setStatusFilter(null)}
                    />
                )}
            </div>

            <div className="grid grid-cols-1 items-start gap-5 lg:grid-cols-3">
                <div className={cn('min-w-0', showHosts ? 'lg:col-span-2' : 'lg:col-span-3')}>
                    <MeetingsList
                        bookings={listBookings}
                        isLoading={isLoading}
                        error={scopeError ?? error}
                        showHost
                        emptyTitle={
                            filteredOut
                                ? t('filteredEmptyTitle', { status: statusFilterLabel })
                                : t('emptyTitle')
                        }
                        emptyDescription={
                            filteredOut ? t('filteredEmptyDescription') : t('emptyDescription')
                        }
                        emptyExtra={
                            filteredOut ? (
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    scale="small"
                                    onClick={() => setStatusFilter(null)}
                                >
                                    {t('showAllMeetings')}
                                </MyButton>
                            ) : undefined
                        }
                    />
                </div>

                {showHosts && (
                    <SideCard
                        title={t('byHost.title')}
                        subtitle={t('byHost.subtitle')}
                        footer={t('byHost.footer')}
                    >
                        {isLoading ? (
                            <div className="flex flex-col gap-2">
                                <Skeleton className="h-6 w-full" />
                                <Skeleton className="h-6 w-full" />
                                <Skeleton className="h-6 w-full" />
                            </div>
                        ) : (
                            <div className="flex flex-col gap-0.5">
                                {hostRows.slice(0, MAX_HOST_BARS).map((row) => {
                                    const selected = hostFilter === row.id;
                                    return (
                                        <BarRow
                                            key={row.id}
                                            stacked
                                            label={row.name}
                                            value={row.count}
                                            max={maxHostCount}
                                            onClick={() =>
                                                setHostFilter(selected ? ALL_HOSTS_VALUE : row.id)
                                            }
                                            className={cn(
                                                selected && 'bg-primary-50 hover:bg-primary-50'
                                            )}
                                        />
                                    );
                                })}
                            </div>
                        )}
                    </SideCard>
                )}
            </div>
        </div>
    );
}

/** Searchable host filter — type to find a host instead of scrolling a long dropdown. */
function HostFilter({
    options,
    value,
    onChange,
}: {
    options: { id: string; name: string }[];
    value: string;
    onChange: (next: string) => void;
}) {
    const { t } = useTranslation('meetingsTeamIndexLazy');
    const [open, setOpen] = useState(false);
    const allHostsLabel = t('allHosts', { count: options.length });
    const selectedLabel =
        value === ALL_HOSTS_VALUE
            ? allHostsLabel
            : (options.find((o) => o.id === value)?.name ?? t('filterByHost'));

    const select = (next: string) => {
        onChange(next);
        setOpen(false);
    };

    return (
        <Popover open={open} onOpenChange={setOpen}>
            <PopoverTrigger asChild>
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="medium"
                    className={cn(
                        'max-w-52 font-normal',
                        value !== ALL_HOSTS_VALUE && 'border-primary-300 bg-primary-50'
                    )}
                    aria-label={t('hostFilterAriaLabel')}
                >
                    <span className="truncate">{selectedLabel}</span>
                    <CaretDown size={14} className="shrink-0 text-neutral-500" />
                </MyButton>
            </PopoverTrigger>
            <PopoverContent className="w-64 p-0" align="start">
                <Command>
                    <CommandInput placeholder={t('searchHostPlaceholder')} />
                    <CommandList>
                        <CommandEmpty>{t('noHostFound')}</CommandEmpty>
                        <CommandGroup>
                            <CommandItem
                                value={allHostsLabel}
                                onSelect={() => select(ALL_HOSTS_VALUE)}
                                className="gap-2"
                            >
                                <Check
                                    size={14}
                                    className={cn(
                                        value === ALL_HOSTS_VALUE ? 'opacity-100' : 'opacity-0'
                                    )}
                                />
                                {allHostsLabel}
                            </CommandItem>
                            {options.map((host) => (
                                <CommandItem
                                    key={host.id}
                                    value={host.name}
                                    onSelect={() => select(host.id)}
                                    className="gap-2"
                                >
                                    <Check
                                        size={14}
                                        className={cn(
                                            value === host.id ? 'opacity-100' : 'opacity-0'
                                        )}
                                    />
                                    <span className="truncate">{host.name}</span>
                                </CommandItem>
                            ))}
                        </CommandGroup>
                    </CommandList>
                </Command>
            </PopoverContent>
        </Popover>
    );
}
