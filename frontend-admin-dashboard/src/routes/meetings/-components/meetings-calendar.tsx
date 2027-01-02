import { useMemo, useState } from 'react';
import {
    addMonths,
    eachDayOfInterval,
    endOfMonth,
    endOfWeek,
    format,
    isSameDay,
    isSameMonth,
    isToday,
    startOfMonth,
    startOfWeek,
    subMonths,
    type Locale,
} from 'date-fns';
import { ar, enUS, fr, hi } from 'date-fns/locale';
import type { TFunction } from 'i18next';
import { useTranslation } from 'react-i18next';
import { CaretLeft, CaretRight } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { BookingInstanceDTO, BookingInstanceStatus } from '../-types/meetings-types';
import { parseUtc, statusToChip } from '../-utils/meetings-utils';
import { SectionCard } from '@/components/design-system/section-card';
import { StatusChip } from '@/components/design-system/status-chips';

const DATE_FNS_LOCALES: Record<string, Locale> = { en: enUS, ar, fr, hi };
const MAX_CHIPS = 3;

const dayKeyOf = (d: Date): string =>
    `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;

const chipTitle = (b: BookingInstanceDTO, t: TFunction): string =>
    b.invitee_name || b.booking_page_title || t('untitledMeeting');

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

interface MeetingsCalendarProps {
    bookings: BookingInstanceDTO[];
    /** Any date within the month being shown. */
    month: Date;
    onMonthChange: (next: Date) => void;
    isLoading?: boolean;
}

/** Month-grid calendar of the host's bookings (reuses the /my-calendar data). */
export const MeetingsCalendar = ({
    bookings,
    month,
    onMonthChange,
    isLoading,
}: MeetingsCalendarProps) => {
    const { t, i18n } = useTranslation('meetingsMeetingsCalendar');
    const dateFnsLocale = DATE_FNS_LOCALES[i18n.language] ?? enUS;
    // Day the admin clicked — its meetings open in a details dialog.
    const [selectedDay, setSelectedDay] = useState<Date | null>(null);
    const gridStart = startOfWeek(startOfMonth(month), { weekStartsOn: 0 });
    const gridEnd = endOfWeek(endOfMonth(month), { weekStartsOn: 0 });
    const days = useMemo(
        () => eachDayOfInterval({ start: gridStart, end: gridEnd }),
        [gridStart, gridEnd]
    );

    // Locale-correct weekday abbreviations for the header row (Sun..Sat), derived
    // from date-fns' own locale data rather than a hardcoded English list.
    const weekdayLabels = useMemo(
        () =>
            eachDayOfInterval({
                start: startOfWeek(new Date(), { weekStartsOn: 0 }),
                end: endOfWeek(new Date(), { weekStartsOn: 0 }),
            }).map((d) => format(d, 'EEE', { locale: dateFnsLocale })),
        [dateFnsLocale]
    );

    const byDay = useMemo(() => {
        const map = new Map<string, BookingInstanceDTO[]>();
        for (const b of bookings) {
            if (b.status === 'CANCELLED' || b.status === 'RESCHEDULED') continue;
            const key = dayKeyOf(parseUtc(b.scheduled_start_utc));
            (map.get(key) ?? map.set(key, []).get(key)!).push(b);
        }
        for (const list of map.values()) {
            list.sort(
                (a, b) =>
                    parseUtc(a.scheduled_start_utc).getTime() - parseUtc(b.scheduled_start_utc).getTime()
            );
        }
        return map;
    }, [bookings]);

    return (
        <SectionCard
            title={format(month, 'MMMM yyyy', { locale: dateFnsLocale })}
            actions={<div className="flex items-center gap-2">
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        layoutVariant="icon"
                        onClick={() => onMonthChange(subMonths(month, 1))}
                        aria-label={t('previousMonth')}
                    >
                        <CaretLeft size={16} />
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        onClick={() => onMonthChange(new Date())}
                    >
                        {t('today')}
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        layoutVariant="icon"
                        onClick={() => onMonthChange(addMonths(month, 1))}
                        aria-label={t('nextMonth')}
                    >
                        <CaretRight size={16} />
                    </MyButton>
                </div>}
            flush
        >

            {/* Weekday header */}
            <div className="grid grid-cols-7 border-b border-neutral-100">
                {weekdayLabels.map((d, idx) => (
                    <div
                        key={idx}
                        className="px-2 py-2 text-center text-caption font-medium capitalize text-neutral-600"
                    >
                        {d}
                    </div>
                ))}
            </div>

            {isLoading ? (
                <div className="flex h-64 items-center justify-center">
                    <DashboardLoader />
                </div>
            ) : (
                <div className="grid grid-cols-7">
                    {days.map((day) => {
                        const items = byDay.get(dayKeyOf(day)) ?? [];
                        const inMonth = isSameMonth(day, month);
                        const today = isToday(day);
                        const clickable = items.length > 0;
                        return (
                            <div
                                key={day.toISOString()}
                                role={clickable ? 'button' : undefined}
                                tabIndex={clickable ? 0 : undefined}
                                aria-label={
                                    clickable
                                        ? t('dayAriaLabel', {
                                              count: items.length,
                                              date: format(day, 'd MMMM yyyy', {
                                                  locale: dateFnsLocale,
                                              }),
                                          })
                                        : undefined
                                }
                                onClick={clickable ? () => setSelectedDay(day) : undefined}
                                onKeyDown={
                                    clickable
                                        ? (e) => {
                                              if (e.key === 'Enter' || e.key === ' ') {
                                                  e.preventDefault();
                                                  setSelectedDay(day);
                                              }
                                          }
                                        : undefined
                                }
                                className={cn(
                                    'min-h-24 border-b border-r border-neutral-100 p-1.5 align-top',
                                    !inMonth && 'bg-neutral-50',
                                    clickable &&
                                        'cursor-pointer transition-colors hover:bg-neutral-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring'
                                )}
                            >
                                <div className="mb-1 flex justify-end">
                                    <span
                                        className={cn(
                                            'flex h-6 w-6 items-center justify-center rounded-full text-caption',
                                            today
                                                ? 'bg-primary font-semibold text-primary-foreground'
                                                : inMonth
                                                  ? 'text-neutral-600'
                                                  : 'text-neutral-500'
                                        )}
                                    >
                                        {format(day, 'd', { locale: dateFnsLocale })}
                                    </span>
                                </div>
                                <div className="flex flex-col gap-1">
                                    {items.slice(0, MAX_CHIPS).map((b) => {
                                        const start = parseUtc(b.scheduled_start_utc);
                                        const chip = (
                                            <span className="flex items-center gap-1 truncate">
                                                <span className="truncate">
                                                    {format(start, 'h:mm a', { locale: dateFnsLocale })} ·{' '}
                                                    {chipTitle(b, t)}
                                                </span>
                                            </span>
                                        );
                                        return b.meet_link ? (
                                            <a
                                                key={b.id}
                                                href={b.meet_link}
                                                target="_blank"
                                                rel="noopener noreferrer"
                                                onClick={(e) => e.stopPropagation()}
                                                title={`${format(start, 'h:mm a', { locale: dateFnsLocale })} — ${chipTitle(b, t)}`}
                                                className="truncate rounded bg-primary-50 px-1.5 py-0.5 text-caption text-primary-700 hover:bg-primary-100"
                                            >
                                                {chip}
                                            </a>
                                        ) : (
                                            <span
                                                key={b.id}
                                                title={`${format(start, 'h:mm a', { locale: dateFnsLocale })} — ${chipTitle(b, t)}`}
                                                className="truncate rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700"
                                            >
                                                {chip}
                                            </span>
                                        );
                                    })}
                                    {items.length > MAX_CHIPS && (
                                        <span className="px-1 text-caption text-neutral-500">
                                            {t('moreCount', { count: items.length - MAX_CHIPS })}
                                        </span>
                                    )}
                                </div>
                            </div>
                        );
                    })}
                </div>
            )}

            {/* Day details: every meeting of the clicked day, with time, invitee and join link. */}
            <MyDialog
                heading={
                    selectedDay
                        ? format(selectedDay, 'EEEE, d MMMM yyyy', { locale: dateFnsLocale })
                        : ''
                }
                open={!!selectedDay}
                onOpenChange={(o) => {
                    if (!o) setSelectedDay(null);
                }}
                dialogWidth="max-w-lg"
            >
                <div className="flex flex-col divide-y divide-neutral-100">
                    {(selectedDay ? (byDay.get(dayKeyOf(selectedDay)) ?? []) : []).map((b) => {
                        const start = parseUtc(b.scheduled_start_utc);
                        const end = parseUtc(b.scheduled_end_utc);
                        return (
                            <div
                                key={b.id}
                                className="flex flex-col gap-1.5 py-3 first:pt-0 last:pb-0"
                            >
                                <div className="flex flex-wrap items-center justify-between gap-2">
                                    <span className="text-body font-semibold text-neutral-900">
                                        {chipTitle(b, t)}
                                    </span>
                                    <StatusChip
                                        text={statusLabel(b.status, t)}
                                        status={statusToChip(b.status)}
                                        textSize="text-caption"
                                    />
                                </div>
                                {b.booking_page_title && b.invitee_name && (
                                    <span className="text-caption text-neutral-500">
                                        {b.booking_page_title}
                                    </span>
                                )}
                                <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-caption text-neutral-500">
                                    <span className="flex items-center gap-1">
                                        {format(start, 'h:mm a', { locale: dateFnsLocale })} –{' '}
                                        {format(end, 'h:mm a', { locale: dateFnsLocale })}
                                    </span>
                                    {b.invitee_email && (
                                        <span className="flex items-center gap-1">
                                            {b.invitee_email}
                                        </span>
                                    )}
                                </div>
                                {b.meet_link && (
                                    <a
                                        href={b.meet_link}
                                        target="_blank"
                                        rel="noopener noreferrer"
                                        className="w-fit text-body font-medium text-primary-600 hover:underline"
                                    >
                                        {t('joinMeeting')}
                                    </a>
                                )}
                            </div>
                        );
                    })}
                </div>
            </MyDialog>
        </SectionCard>
    );
};
