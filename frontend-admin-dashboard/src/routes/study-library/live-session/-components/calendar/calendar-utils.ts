import {
    addDays,
    endOfMonth,
    endOfWeek,
    format,
    startOfMonth,
    startOfWeek,
    subDays,
} from 'date-fns';
import { fromZonedTime } from 'date-fns-tz';
import type { SessionSearchResponseItem } from '../../-services/utils';

const DEFAULT_TIMEZONE = 'Asia/Kolkata';

export type CalendarClassStatus = 'live' | 'upcoming' | 'past';

export interface CalendarClass {
    item: SessionSearchResponseItem;
    start: Date;
    end: Date;
    batches: string[];
    teachers: string[];
}

/** The parts of `instituteDetails.batches_for_sessions` the filters need. */
export interface CalendarBatch {
    id: string;
    level: { level_name: string };
    session: { session_name: string };
    package_dto: { id: string; package_name: string };
}

/** "default" is the placeholder name for a level or session the institute never created. */
const cleanName = (name?: string | null): string => {
    const value = (name ?? '').trim();
    return /^default$/i.test(value) ? '' : value.replace(/^default\s+/i, '');
};

export const batchLabel = (level?: string, course?: string, session?: string): string => {
    const head = [cleanName(level), cleanName(course)].filter(Boolean).join(' ');
    return [head, cleanName(session)].filter(Boolean).join(', ');
};

export const courseOptions = (batches: CalendarBatch[]) => {
    const byId = new Map<string, string>();
    batches.forEach((b) => byId.set(b.package_dto.id, cleanName(b.package_dto.package_name)));
    return Array.from(byId, ([value, label]) => ({ value, label })).sort((a, b) =>
        a.label.localeCompare(b.label)
    );
};

export const batchOptions = (batches: CalendarBatch[], courseId: string) =>
    batches
        .filter((b) => !courseId || b.package_dto.id === courseId)
        .map((b) => ({
            value: b.id,
            label: batchLabel(
                b.level.level_name,
                b.package_dto.package_name,
                b.session.session_name
            ),
        }));

/** Batch ids to search for; `undefined` means no batch filter at all. */
export const batchIdsFor = (
    batches: CalendarBatch[],
    courseId: string,
    batchId: string
): string[] | undefined => {
    if (batchId) return [batchId];
    if (!courseId) return undefined;
    return batches.filter((b) => b.package_dto.id === courseId).map((b) => b.id);
};

/** The days drawn for a month, and the (one day wider) range to ask the server for. */
export const monthRange = (month: Date) => {
    const gridStart = startOfWeek(startOfMonth(month));
    const gridEnd = endOfWeek(endOfMonth(month));
    return {
        gridStart,
        gridEnd,
        // Class dates are in each class's own timezone, so a class can land one day
        // earlier or later for the viewer.
        from: format(subDays(gridStart, 1), 'yyyy-MM-dd'),
        to: format(addDays(gridEnd, 1), 'yyyy-MM-dd'),
    };
};

const timeOnly = (value: string) =>
    (value.split('T').pop() ?? value).replace(/[+-]\d{2}:\d{2}$|Z$/, '');

export const toCalendarClass = (item: SessionSearchResponseItem): CalendarClass => {
    const zone = item.timezone || DEFAULT_TIMEZONE;
    const day = item.meeting_date.slice(0, 10);
    const start = fromZonedTime(`${day}T${timeOnly(item.start_time)}`, zone);
    let end = item.last_entry_time
        ? fromZonedTime(`${day}T${timeOnly(item.last_entry_time)}`, zone)
        : start;
    // 23:00 to 00:30 ends the next day.
    if (end < start) end = addDays(end, 1);

    return {
        item,
        start,
        end,
        batches: (item.package_session_details ?? [])
            .map((d) => batchLabel(d.level_name, d.package_name, d.session_name))
            .filter(Boolean),
        teachers: (item.instructors ?? [])
            .map((i) => (i.full_name || i.email || '').trim())
            .filter(Boolean),
    };
};

export const dayKey = (date: Date): string => format(date, 'yyyy-MM-dd');

/** Classes keyed by the viewer's local day, earliest first. */
export const groupByDay = (items: SessionSearchResponseItem[]): Map<string, CalendarClass[]> => {
    const map = new Map<string, CalendarClass[]>();
    items
        .map(toCalendarClass)
        .filter((c) => !Number.isNaN(c.start.getTime()))
        .sort((a, b) => a.start.getTime() - b.start.getTime())
        .forEach((c) => {
            const key = dayKey(c.start);
            map.set(key, [...(map.get(key) ?? []), c]);
        });
    return map;
};

export const classStatus = (c: CalendarClass, now: Date = new Date()): CalendarClassStatus => {
    if (now < c.start) return 'upcoming';
    return now <= c.end ? 'live' : 'past';
};

/**
 * The server already filters on `assigned_to_me`; this keeps a teacher's view right
 * against a server that does not know the flag yet. A class whose instructor lookup
 * failed carries no list, and is kept.
 */
export const isTaughtBy = (item: SessionSearchResponseItem, userId: string): boolean =>
    !item.instructors?.length || item.instructors.some((i) => i.user_id === userId);

/** Everyone assigned to one of these classes, for the team member filter. */
export const teacherOptions = (items: SessionSearchResponseItem[]) => {
    const byId = new Map<string, string>();
    items.forEach((item) =>
        item.instructors?.forEach((i) => {
            const name = (i.full_name || i.email || '').trim();
            if (name) byId.set(i.user_id, name);
        })
    );
    return Array.from(byId, ([value, label]) => ({ value, label })).sort((a, b) =>
        a.label.localeCompare(b.label)
    );
};

/** The filter an admin picks. Unlike `isTaughtBy`, a class with no list does not match. */
export const isAssignedTo = (item: SessionSearchResponseItem, userId: string): boolean =>
    !!item.instructors?.some((i) => i.user_id === userId);
