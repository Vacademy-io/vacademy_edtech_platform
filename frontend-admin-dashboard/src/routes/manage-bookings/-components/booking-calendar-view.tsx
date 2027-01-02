import { useState } from 'react';
import { BookingType } from '../-types/booking-types';
import { useUserCalendar, useUserBasicDetails } from '../-hooks/use-booking-data';
import {
    format,
    startOfMonth,
    endOfMonth,
    startOfWeek,
    endOfWeek,
    eachDayOfInterval,
    isSameMonth,
    isSameDay,
    addMonths,
    subMonths,
} from 'date-fns';
import { CaretLeft, CaretRight } from '@phosphor-icons/react';
import { getTokenDecodedData, getTokenFromCookie } from '@/lib/auth/sessionUtility';
import { TokenKey } from '@/constants/auth/tokens';
import { MyButton } from '@/components/design-system/button';
import { EmptyState } from '@/components/design-system/empty-state';
import { StatusPill } from '@/components/design-system/status-chips';
import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';
import { codeToWords, formatDate } from '@/lib/formatters';

interface BookingCalendarViewProps {
    bookingType: BookingType;
}

export const BookingCalendarView = ({ bookingType }: BookingCalendarViewProps) => {
    const [currentMonth, setCurrentMonth] = useState(new Date());
    const [selectedDate, setSelectedDate] = useState<Date | null>(null);

    const accessToken = getTokenFromCookie(TokenKey.accessToken);
    const tokenData = getTokenDecodedData(accessToken);
    const userId = tokenData?.user || '';

    const startDate = format(startOfMonth(currentMonth), 'yyyy-MM-dd');
    const endDate = format(endOfMonth(currentMonth), 'yyyy-MM-dd');

    const { data: events, isLoading } = useUserCalendar(userId, startDate, endDate);

    // Filter events by booking type if needed.
    // The requirement says "Calendar has events for this month".
    // And user drills down from a Booking Type. It implies they want to see events of THIS type.
    const filteredEvents =
        events?.filter((e) => {
            // Depending on backend, we might simulate filtering.
            // Or if the API does not filter, we do it here.
            // Assuming we want to show events related to this booking type mostly.
            return e.booking_type_id === bookingType.id || e.booking_type_name === bookingType.type;
        }) || [];

    const days = eachDayOfInterval({
        start: startOfWeek(startOfMonth(currentMonth)),
        end: endOfWeek(endOfMonth(currentMonth)),
    });

    // Extract all participant IDs from visible events
    const allParticipantIds = new Set<string>();
    filteredEvents.forEach((e) => {
        if (e.participants) {
            e.participants.forEach((p) => {
                if (p.source_type === 'USER') {
                    allParticipantIds.add(p.source_id);
                }
            });
        }
    });

    const { data: userDetails } = useUserBasicDetails(Array.from(allParticipantIds) as string[]);
    const userMap = new Map((userDetails || []).map((u) => [u.user_id, u]));

    const getParticipantSummary = (event: any, detailed: boolean = false) => {
        const ids: string[] = [];
        if (event.participants) {
            event.participants.forEach((p: any) => {
                if (p.source_type === 'USER') ids.push(p.source_id);
            });
        }

        if (ids.length === 0) return null;

        if (detailed) {
            // Return full list of names for detailed view
            return ids
                .map((id) => userMap.get(id)) // Get the user object
                .filter(Boolean) // Filter out undefined users
                .map((user) => (user ? `${user.first_name} ${user.last_name || ''}`.trim() : ''))
                .join(', ');
        }

        const count = ids.length;
        if (count === 1) {
            const userId = ids[0];
            if (!userId) return null; // Should not happen given logic, but satisfies TS
            const user = userMap.get(userId);
            return user ? `${user.first_name}` : userId;
        }
        return `${count} Participants`;
    };

    const nextMonth = () => setCurrentMonth(addMonths(currentMonth, 1));
    const prevMonth = () => setCurrentMonth(subMonths(currentMonth, 1));

    if (selectedDate) {
        const dayEvents = filteredEvents
            .filter((e) => isSameDay(new Date(e.date), selectedDate))
            .sort((a, b) => a.start_time.localeCompare(b.start_time));

        return (
            <div className="flex flex-col gap-4">
                <div className="flex flex-wrap items-center gap-3">
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        onClick={() => setSelectedDate(null)}
                    >
                        <CaretLeft size={16} className="rtl:rotate-180" /> Back to month
                    </MyButton>
                    <h2 className="text-title text-neutral-900">
                        {formatDate(selectedDate, {
                            weekday: 'long',
                            day: 'numeric',
                            month: 'long',
                            year: 'numeric',
                        })}
                    </h2>
                </div>

                {dayEvents.length === 0 ? (
                    <EmptyState compact title="Nothing on this day" />
                ) : (
                    <ul className="divide-y divide-neutral-200 rounded-xl border border-neutral-200">
                        {dayEvents.map((event) => (
                            <li
                                key={event.schedule_id}
                                className="flex flex-wrap items-start gap-x-4 gap-y-1 px-4 py-3"
                            >
                                <span className="w-28 shrink-0 text-body tabular-nums text-neutral-600">
                                    {event.start_time.slice(0, 5)} – {event.end_time.slice(0, 5)}
                                </span>
                                <span className="min-w-0 flex-1">
                                    <span className="block text-body font-medium text-neutral-900">
                                        {event.title}
                                    </span>
                                    <span className="block text-caption text-neutral-600">
                                        {[event.subject, getParticipantSummary(event, true)]
                                            .filter(Boolean)
                                            .join(' · ')}
                                    </span>
                                </span>
                                {event.status && (
                                    <StatusPill tone={event.status === 'LIVE' ? 'success' : 'neutral'}>
                                        {codeToWords(event.status)}
                                    </StatusPill>
                                )}
                            </li>
                        ))}
                    </ul>
                )}
            </div>
        );
    }

    return (
        <div className="flex flex-col gap-4">
            <div className="flex items-center justify-between gap-3">
                <h2 className="text-title text-neutral-900">
                    {formatDate(currentMonth, { day: undefined, month: 'long', year: 'numeric' })}
                </h2>
                <div className="flex gap-2">
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        layoutVariant="icon"
                        onClick={prevMonth}
                        aria-label="Earlier month"
                    >
                        <CaretLeft size={16} className="rtl:rotate-180" />
                    </MyButton>
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        layoutVariant="icon"
                        onClick={nextMonth}
                        aria-label="Later month"
                    >
                        <CaretRight size={16} className="rtl:rotate-180" />
                    </MyButton>
                </div>
            </div>

            {isLoading ? (
                <Skeleton className="h-96 rounded-xl" />
            ) : (
                <div className="grid grid-cols-7 gap-px overflow-hidden rounded-xl border border-neutral-200 bg-neutral-200">
                    {['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'].map((day) => (
                        <div
                            key={day}
                            className="bg-neutral-50 p-2 text-center text-caption font-medium text-neutral-600"
                        >
                            {day}
                        </div>
                    ))}

                    {days.map((day) => {
                        const dayEvents = filteredEvents.filter((e) =>
                            isSameDay(new Date(e.date), day)
                        );
                        return (
                            <button
                                key={day.toISOString()}
                                type="button"
                                onClick={() => setSelectedDate(day)}
                                className={cn(
                                    'flex min-h-24 min-w-0 flex-col gap-1 p-2 text-start transition-colors hover:bg-neutral-50',
                                    isSameMonth(day, currentMonth)
                                        ? 'bg-card text-neutral-900'
                                        : 'bg-neutral-50 text-neutral-500'
                                )}
                            >
                                <span className="self-end text-caption tabular-nums">
                                    {format(day, 'd')}
                                </span>
                                {dayEvents.map((event) => (
                                    <span
                                        key={event.schedule_id}
                                        title={[event.title, getParticipantSummary(event)]
                                            .filter(Boolean)
                                            .join(' · ')}
                                        className="block w-full truncate rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700"
                                    >
                                        <span className="tabular-nums text-neutral-600">
                                            {event.start_time.slice(0, 5)}
                                        </span>{' '}
                                        {event.title}
                                    </span>
                                ))}
                            </button>
                        );
                    })}
                </div>
            )}
        </div>
    );
};
