import { format, type Locale } from 'date-fns';
import { ar, enUS, fr, hi } from 'date-fns/locale';
import type { TFunction } from 'i18next';
import { useTranslation } from 'react-i18next';
import { ArrowSquareOut } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { StatusChip } from '@/components/design-system/status-chips';
import { MyButton } from '@/components/design-system/button';
import { BookingInstanceDTO, BookingInstanceStatus } from '../-types/meetings-types';
import { groupBookingsByDay, parseUtc, statusToChip } from '../-utils/meetings-utils';
import { EmptyState } from '@/components/design-system/empty-state';

const DATE_FNS_LOCALES: Record<string, Locale> = { en: enUS, ar, fr, hi };

const STATUS_KEY: Record<string, string> = {
    CONFIRMED: 'status.confirmed',
    PENDING: 'status.pending',
    COMPLETED: 'status.completed',
    NO_SHOW: 'status.noShow',
    CANCELLED: 'status.cancelled',
    RESCHEDULED: 'status.rescheduled',
};

const statusLabel = (status: BookingInstanceStatus, t: TFunction): string =>
    t(STATUS_KEY[status] ?? status, status);

interface MeetingsListProps {
    bookings: BookingInstanceDTO[];
    isLoading: boolean;
    error: unknown;
    /** Show the host name on each row (Team Meetings view). */
    showHost?: boolean;
    emptyTitle: string;
    emptyDescription: string;
    /** Extra content under the empty state (e.g. a next-meeting hint). */
    emptyExtra?: React.ReactNode;
}

const bookingTitle = (booking: BookingInstanceDTO, t: TFunction): string =>
    booking.booking_page_title || booking.invitee_name || t('untitledMeeting');

const MeetingRow = ({
    booking,
    showHost,
    t,
    dateFnsLocale,
}: {
    booking: BookingInstanceDTO;
    showHost: boolean;
    t: TFunction;
    dateFnsLocale: Locale;
}) => {
    const start = parseUtc(booking.scheduled_start_utc);
    const end = parseUtc(booking.scheduled_end_utc);
    const cancelled = booking.status === 'CANCELLED';
    const title = bookingTitle(booking, t);
    // The title is often the invitee's name already — don't repeat it below.
    const showInvitee = !!booking.invitee_name && booking.invitee_name !== title;

    const facts = [
        showHost && booking.host_name && `${t('hostedBy')} ${booking.host_name}`,
        showInvitee && `${t('with')} ${booking.invitee_name}`,
        booking.invitee_email,
    ].filter(Boolean);

    return (
        <li className="flex flex-col gap-2 px-4 py-3 sm:flex-row sm:items-center sm:justify-between">
            <div className={cn('flex min-w-0 items-start gap-4', cancelled && 'opacity-60')}>
                <span className="w-20 shrink-0 text-body tabular-nums">
                    <span className="block font-medium text-neutral-900">
                        {format(start, 'h:mm a', { locale: dateFnsLocale })}
                    </span>
                    <span className="block text-caption text-neutral-500">
                        {format(end, 'h:mm a', { locale: dateFnsLocale })}
                    </span>
                </span>
                <span className="min-w-0">
                    <span className="block truncate text-body font-semibold text-neutral-900">
                        {title}
                    </span>
                    {facts.length > 0 && (
                        <span className="block break-words text-caption text-neutral-600">
                            {facts.join(' · ')}
                        </span>
                    )}
                </span>
            </div>
            <div className="flex shrink-0 items-center gap-2">
                <StatusChip
                    text={statusLabel(booking.status, t)}
                    status={statusToChip(booking.status)}
                    textSize="text-caption"
                />
                {booking.meet_link && !cancelled && (
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        className="sm:min-w-0"
                        onClick={() =>
                            window.open(booking.meet_link ?? '', '_blank', 'noopener,noreferrer')
                        }
                    >
                        <ArrowSquareOut className="size-3.5" />
                        {t('join')}
                    </MyButton>
                )}
            </div>
        </li>
    );
};

export const MeetingsList = ({
    bookings,
    isLoading,
    error,
    showHost = false,
    emptyTitle,
    emptyDescription,
    emptyExtra,
}: MeetingsListProps) => {
    const { t, i18n } = useTranslation('meetingsMeetingsList');
    const dateFnsLocale = DATE_FNS_LOCALES[i18n.language] ?? enUS;

    if (isLoading) {
        return (
            <div className="flex min-h-40 items-center justify-center">
                <DashboardLoader />
            </div>
        );
    }

    if (error) {
        return (
            <EmptyState
                tone="danger"
                title={t('errorTitle')}
                description={t('errorDescription')}
            />
        );
    }

    if (bookings.length === 0) {
        return (
            <EmptyState title={emptyTitle} description={emptyDescription} action={emptyExtra} />
        );
    }

    const days = groupBookingsByDay(bookings);

    return (
        <div className="flex flex-col gap-5">
            {days.map(({ dayKey, date, items }) => (
                <div key={dayKey} className="flex flex-col gap-2">
                    <h3 className="text-body font-semibold text-neutral-900">
                        {format(date, 'EEEE, d MMMM', { locale: dateFnsLocale })}
                    </h3>
                    <ul className="divide-y divide-neutral-100 rounded-xl border border-neutral-200 bg-card">
                        {items.map((booking) => (
                            <MeetingRow
                                key={booking.id}
                                booking={booking}
                                showHost={showHost}
                                t={t}
                                dateFnsLocale={dateFnsLocale}
                            />
                        ))}
                    </ul>
                </div>
            ))}
        </div>
    );
};
