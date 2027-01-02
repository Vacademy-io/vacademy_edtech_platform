import { X } from '@phosphor-icons/react';
import type { BookingInstanceDTO } from '../-types/meetings-types';
import { parseUtc } from '../-utils/meetings-utils';
import { PageHeader } from '@/components/design-system/page-header';
import { SectionCard } from '@/components/design-system/section-card';

/*
 * Small layout pieces shared by My Schedule and Team Meetings. Everything here
 * works on bookings the page has already loaded — no requests of its own.
 */

/** Status → its label key in the `meetingsMeetingsList` namespace. */
export const MEETING_STATUS_KEY: Record<string, string> = {
    CONFIRMED: 'status.confirmed',
    PENDING: 'status.pending',
    COMPLETED: 'status.completed',
    NO_SHOW: 'status.noShow',
    CANCELLED: 'status.cancelled',
    RESCHEDULED: 'status.rescheduled',
};

/** Cancelled / rescheduled rows no longer take time on anyone's calendar. */
export const isActiveBooking = (b: BookingInstanceDTO): boolean =>
    b.status !== 'CANCELLED' && b.status !== 'RESCHEDULED';

/** Minutes on calls, from each active meeting's own start and end time. */
export const bookedMinutes = (bookings: BookingInstanceDTO[]): number =>
    bookings.filter(isActiveBooking).reduce((sum, b) => {
        const minutes =
            (parseUtc(b.scheduled_end_utc).getTime() - parseUtc(b.scheduled_start_utc).getTime()) /
            60000;
        return sum + (Number.isFinite(minutes) && minutes > 0 ? minutes : 0);
    }, 0);

/** Splits minutes into whole hours + leftover minutes for a "2h 30m" style label. */
export const splitMinutes = (total: number): { hours: number; minutes: number } => {
    const rounded = Math.round(total);
    return { hours: Math.floor(rounded / 60), minutes: rounded % 60 };
};

/** The top of My Schedule and Team Meetings. */
export function MeetingsPageHeader({
    title,
    subtitle,
    badge,
    actions,
}: {
    title: string;
    subtitle: string;
    badge?: React.ReactNode;
    actions?: React.ReactNode;
}) {
    return <PageHeader title={title} description={subtitle} meta={badge} actions={actions} />;
}

/** A block in the right column, with an optional note at its foot. */
export function SideCard({
    title,
    subtitle,
    action,
    footer,
    children,
}: {
    title: string;
    subtitle?: string;
    action?: React.ReactNode;
    footer?: string;
    children: React.ReactNode;
}) {
    return (
        <SectionCard
            title={title}
            description={subtitle}
            actions={action}
            bodyClassName="flex flex-col gap-3"
        >
            {children}
            {footer && <p className="text-caption text-neutral-500">{footer}</p>}
        </SectionCard>
    );
}

/** "Showing: Pending ×" chip so an active status filter is always visible and clearable. */
export function ActiveFilterChip({
    label,
    clearLabel,
    onClear,
}: {
    label: string;
    clearLabel: string;
    onClear: () => void;
}) {
    return (
        <span className="inline-flex items-center gap-1 rounded-full border border-primary-300 bg-primary-50 py-0.5 pe-1 ps-2.5 text-caption font-medium text-primary-700">
            {label}
            <button
                type="button"
                onClick={onClear}
                title={clearLabel}
                aria-label={clearLabel}
                className="flex size-5 items-center justify-center rounded-full hover:bg-primary-100"
            >
                <X size={12} weight="bold" />
            </button>
        </span>
    );
}
