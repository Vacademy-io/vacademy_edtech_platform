import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import {
    addMonths,
    eachDayOfInterval,
    endOfMonth,
    endOfWeek,
    format,
    isSameMonth,
    isToday,
    startOfMonth,
    startOfWeek,
    subMonths,
} from 'date-fns';
import { CaretLeft, CaretRight } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import { formatDate, formatDateTime } from '@/lib/formatters';
import { cn } from '@/lib/utils';
import { DefaultClassFacts } from '../view/-components/SessionDetailCards';
import { STATUS_STYLE } from './calendar/calendar-class-card';

type Status = 'live' | 'upcoming' | 'past';

interface Session {
    id: string;
    time: string;
    duration: number | string;
    link: string;
    status?: Status;
    startDate?: Date;
    default_class_link?: string | null;
    defaultClassName?: string | null;
    learner_button_config?: {
        text: string;
        url: string;
        background_color: string;
        text_color: string;
        visible: boolean;
    } | null;
    /** Per-schedule platform ('zoom', 'google meet', …) — decides the host entry point. */
    linkType?: string | null;
}

interface DaySchedule {
    date: string;
    sessions: Session[];
}

interface SessionCalendarViewProps {
    schedules: DaySchedule[];
    /**
     * Returns the "Start as Host" handler for a schedule, or null when that
     * platform has no host entry point. Without it the calendar would only
     * offer the participant Join link, which is how a recurring Zoom class
     * left its host with no way to start the meeting.
     */
    getHostAction?: (session: Session) => (() => void) | null;
    /** What that button says, when it is not "Start as Host". */
    hostLabel?: string;
}

const STATUSES: Status[] = ['live', 'upcoming', 'past'];
const STATUS_TONE: Record<Status, StatusTone> = {
    live: 'danger',
    upcoming: 'brand',
    past: 'neutral',
};
const SHOWN_PER_DAY = 2;

const startOf = (session: Session): string =>
    (session.startDate &&
        formatDateTime(session.startDate, {
            day: undefined,
            month: undefined,
            year: undefined,
        })) ||
    session.time;

/** The days of one repeating class, a month at a time. Same look as the all-classes calendar. */
export function SessionCalendarView({
    schedules,
    getHostAction,
    hostLabel,
}: SessionCalendarViewProps) {
    const { t } = useTranslation('studyLibrarySessionCalendarView');
    const [month, setMonth] = useState(new Date());
    const [selectedDate, setSelectedDate] = useState<Date | null>(null);

    const days = eachDayOfInterval({
        start: startOfWeek(startOfMonth(month)),
        end: endOfWeek(endOfMonth(month)),
    });
    const sessionsOn = (date: Date) =>
        schedules.find((s) => s.date === format(date, 'yyyy-MM-dd'))?.sessions ?? [];
    const selected = selectedDate ? sessionsOn(selectedDate) : [];

    const weekDays = [
        t('weekday.sun'),
        t('weekday.mon'),
        t('weekday.tue'),
        t('weekday.wed'),
        t('weekday.thu'),
        t('weekday.fri'),
        t('weekday.sat'),
    ];

    return (
        <div>
            <div className="flex flex-wrap items-center justify-between gap-3 pb-3">
                <div className="flex items-center gap-2">
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        layoutVariant="icon"
                        aria-label={formatDate(subMonths(month, 1), MONTH)}
                        onClick={() => setMonth(subMonths(month, 1))}
                    >
                        <CaretLeft className="rtl:-scale-x-100" />
                    </MyButton>
                    <h3 className="min-w-36 text-center text-body font-semibold text-neutral-900">
                        {formatDate(month, MONTH)}
                    </h3>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        layoutVariant="icon"
                        aria-label={formatDate(addMonths(month, 1), MONTH)}
                        onClick={() => setMonth(addMonths(month, 1))}
                    >
                        <CaretRight className="rtl:-scale-x-100" />
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        onClick={() => setMonth(new Date())}
                    >
                        {t('today')}
                    </MyButton>
                </div>
                <ul className="flex flex-wrap items-center gap-x-3 gap-y-1 text-caption text-neutral-600">
                    {STATUSES.map((status) => (
                        <li key={status} className="flex items-center gap-1.5">
                            <span
                                aria-hidden
                                className={cn('size-2 rounded-full', STATUS_STYLE[status].dot)}
                            />
                            {t(`legend.${status}Class`)}
                        </li>
                    ))}
                </ul>
            </div>

            <div className="overflow-x-auto rounded-lg border border-neutral-200">
                <div className="min-w-table-sm">
                <div className="grid grid-cols-7 border-b border-neutral-200">
                    {weekDays.map((day) => (
                        <div
                            key={day}
                            className="py-2 text-center text-caption font-medium text-neutral-600"
                        >
                            {day}
                        </div>
                    ))}
                </div>
                <div className="grid grid-cols-7 gap-px bg-neutral-100">
                    {days.map((day) => {
                        const sessions = sessionsOn(day);
                        const inMonth = isSameMonth(day, month);
                        return (
                            <button
                                key={day.toISOString()}
                                type="button"
                                disabled={sessions.length === 0}
                                onClick={() => setSelectedDate(day)}
                                className={cn(
                                    'flex min-h-16 min-w-0 flex-col gap-1 bg-card p-1 text-start sm:min-h-24 sm:p-1.5',
                                    !inMonth && 'bg-neutral-50',
                                    sessions.length > 0 &&
                                        'transition-colors hover:bg-neutral-50 focus-visible:z-10 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring'
                                )}
                            >
                                <span
                                    className={cn(
                                        'flex size-6 items-center justify-center self-end rounded-full text-caption tabular-nums',
                                        isToday(day)
                                            ? 'bg-primary-500 font-semibold text-primary-foreground'
                                            : inMonth
                                              ? 'text-neutral-700'
                                              : 'text-neutral-500'
                                    )}
                                >
                                    {format(day, 'd')}
                                </span>
                                {sessions.slice(0, SHOWN_PER_DAY).map((session) => (
                                    <span
                                        key={session.id}
                                        className={cn(
                                            'truncate rounded-full px-2 py-0.5 text-caption font-medium tabular-nums',
                                            STATUS_STYLE[session.status ?? 'past'].chip
                                        )}
                                    >
                                        {startOf(session)}
                                    </span>
                                ))}
                                {sessions.length > SHOWN_PER_DAY && (
                                    <span className="px-1.5 text-caption text-neutral-600">
                                        {t('moreSessions', {
                                            count: sessions.length - SHOWN_PER_DAY,
                                        })}
                                    </span>
                                )}
                            </button>
                        );
                    })}
                </div>
                </div>
            </div>

            <MyDialog
                heading={t('sessionsFor', { date: selectedDate ? formatDate(selectedDate) : '' })}
                open={!!selectedDate}
                onOpenChange={(open) => {
                    if (!open) setSelectedDate(null);
                }}
            >
                <DefaultClassFacts
                    session={selected[0]}
                    labels={{
                        name: plainLabel(t('classNameLabel')),
                        link: plainLabel(t('linkLabel')),
                        button: plainLabel(t('customButtonLabel')),
                    }}
                />
                <ul className="divide-y divide-neutral-200">
                    {selected.map((session) => {
                        const start = getHostAction?.(session);
                        const status = session.status;
                        return (
                            <li
                                key={session.id}
                                className="flex flex-wrap items-center justify-between gap-3 py-3"
                            >
                                <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
                                    <span className="text-body font-semibold tabular-nums text-neutral-900">
                                        {startOf(session)}
                                    </span>
                                    <span className="text-caption tabular-nums text-neutral-600">
                                        {t('durationMinutes', {
                                            count: Number(session.duration) || 0,
                                        })}
                                    </span>
                                    <StatusPill tone={status ? STATUS_TONE[status] : 'neutral'}>
                                        {t(`status.${status ?? 'scheduled'}`)}
                                    </StatusPill>
                                </div>
                                <div className="flex flex-wrap items-center gap-2">
                                    <MyButton
                                        asChild
                                        buttonType={start || status === 'past' ? 'secondary' : 'primary'}
                                    >
                                        <a
                                            href={session.link}
                                            target="_blank"
                                            rel="noopener noreferrer"
                                        >
                                            {t('joinSession')}
                                        </a>
                                    </MyButton>
                                    {start && (
                                        <MyButton type="button" onClick={start}>
                                            {hostLabel ?? t('startAsHost')}
                                        </MyButton>
                                    )}
                                </div>
                            </li>
                        );
                    })}
                </ul>
            </MyDialog>
        </div>
    );
}

const MONTH: Intl.DateTimeFormatOptions = { day: undefined, month: 'long', year: 'numeric' };

/** The words were written for "Link: …" on one line; here they stand above the answer. */
const plainLabel = (text: string) => text.replace(/\s*[:：]\s*$/, '');
