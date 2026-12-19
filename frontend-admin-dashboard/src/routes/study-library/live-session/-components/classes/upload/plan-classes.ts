import { addDays, format, parseISO } from 'date-fns';
import type {
    LiveSessionStep1RequestDTO,
    LiveSessionStep2RequestDTO,
} from '../../../-constants/helper';
import { WEEK, type Day, type Period, type SheetTimetable } from './read-timetable';

/** Who a table of the sheet is about. Its cells then name the other side. */
export type TableIs = 'TEACHER' | 'BATCH';

/** What a name in the sheet stands for. */
export interface Match {
    skip?: boolean;
    teacherId?: string;
    batchIds?: string[];
    subject?: string;
}

export interface Slot {
    day: Day;
    start: string;
    end: string;
}

/** One weekly class: a teacher, their batches and every time they meet in the week. */
export interface PlannedClass {
    key: string;
    title: string;
    subject: string;
    teacherId: string;
    batchIds: string[];
    slots: Slot[];
}

const HONORIFICS = /^(sir|madam|maam|mam|miss|mrs|mr|ms|dr|prof|professor|teacher)$/;
const ROMAN: Record<string, string> = {
    i: '1',
    ii: '2',
    iii: '3',
    iv: '4',
    v: '5',
    vi: '6',
    vii: '7',
    viii: '8',
    ix: '9',
    x: '10',
    xi: '11',
    xii: '12',
};

const words = (text: string): string[] =>
    text
        .toLowerCase()
        .replace(/['’.]/g, '')
        .split(/[^\p{L}\p{M}\p{N}]+/u)
        .filter((w) => w && !HONORIFICS.test(w))
        .map((w) => ROMAN[w] ?? w.replace(/^(\d+)(st|nd|rd|th)$/, '$1'));

/** The one option holding every word of the name. None when two or more do: a person decides. */
export const guess = (
    name: string,
    options: { value: string; label: string }[]
): string | undefined => {
    const only = (text: string) => {
        const wanted = words(text);
        if (!wanted.length) return undefined;
        const found = options.filter((o) => {
            const has = new Set(words(o.label));
            return wanted.every((w) => has.has(w));
        });
        return found.length === 1 ? found[0]?.value : undefined;
    };
    return only(name) ?? only(name.replace(/\([^)]*\)/g, ' '));
};

/** "Lunch" or "Library" in a timetable is not a class anyone teaches. */
export const looksLikeNoClass = (label: string): boolean =>
    /^[-–—x.\s]*$|\b(break|lunch|recess|interval|assembly|holiday|free|off)\b/i.test(label);

export const isComplete = (match: Match | undefined, needs: TableIs): boolean =>
    !!match &&
    (!!match.skip || (needs === 'TEACHER' ? !!match.teacherId : !!match.batchIds?.length));

export const isPeriodValid = (p: Period): boolean => !!p.start && !!p.end && p.start < p.end;

/** One class for each teacher, set of batches and subject. */
export const planClasses = (
    sheet: SheetTimetable,
    tableIs: TableIs,
    tables: Record<string, Match>,
    cells: Record<string, Match>
): PlannedClass[] => {
    const times = new Map(sheet.periods.map((p) => [p.label, p]));
    const planned = new Map<string, PlannedClass>();
    sheet.tables.forEach((table) =>
        table.cells.forEach((cell) => {
            const own = tables[table.title];
            const other = cells[cell.label];
            const period = times.get(cell.period);
            if (!own || !other || own.skip || other.skip || !period) return;
            const teacher = tableIs === 'TEACHER' ? own : other;
            const batch = tableIs === 'TEACHER' ? other : own;
            if (!teacher.teacherId || !batch.batchIds?.length) return;
            const subject = teacher.subject?.trim() ?? '';
            const batchIds = [...batch.batchIds].sort();
            const key = [teacher.teacherId, batchIds.join(','), subject.toLowerCase()].join('|');
            const name = tableIs === 'TEACHER' ? cell.label : table.title;
            const entry = planned.get(key) ?? {
                key,
                title: subject ? `${subject}: ${name}` : name,
                subject,
                teacherId: teacher.teacherId,
                batchIds,
                slots: [],
            };
            const slot = { day: cell.day, start: period.start, end: period.end };
            if (!entry.slots.some((s) => s.day === slot.day && s.start === slot.start))
                entry.slots.push(slot);
            planned.set(key, entry);
        })
    );
    return [...planned.values()].map((c) => ({
        ...c,
        slots: c.slots.sort(
            (a, b) => WEEK.indexOf(a.day) - WEEK.indexOf(b.day) || a.start.localeCompare(b.start)
        ),
    }));
};

export interface PlanClash {
    kind: 'TEACHER' | 'BATCH' | 'ROOM';
    resourceId: string;
    day: Day;
    start: string;
    titles: [string, string];
}

/** The same teacher, batch or room twice at once inside the sheet itself. */
export const clashesInPlan = (
    classes: PlannedClass[],
    rooms: Record<string, string>
): PlanClash[] => {
    const found: PlanClash[] = [];
    classes.forEach((a, i) =>
        classes.slice(i + 1).forEach((b) => {
            const shared: Pick<PlanClash, 'kind' | 'resourceId'>[] = [];
            if (a.teacherId === b.teacherId)
                shared.push({ kind: 'TEACHER', resourceId: a.teacherId });
            a.batchIds
                .filter((id) => b.batchIds.includes(id))
                .forEach((resourceId) => shared.push({ kind: 'BATCH', resourceId }));
            const room = rooms[a.key];
            if (room && room === rooms[b.key]) shared.push({ kind: 'ROOM', resourceId: room });
            if (!shared.length) return;
            a.slots.forEach((x) =>
                b.slots
                    .filter((y) => x.day === y.day && x.start < y.end && y.start < x.end)
                    .forEach(() =>
                        shared.forEach((s) =>
                            found.push({
                                ...s,
                                day: x.day,
                                start: x.start,
                                titles: [a.title, b.title],
                            })
                        )
                    )
            );
        })
    );
    return found;
};

/** Every date the class meets from `from` to `to`, both included, in order. */
export const datesOf = (
    slots: Slot[],
    from: string,
    to: string
): { date: string; startTime: string; endTime: string }[] => {
    const dates: { date: string; startTime: string; endTime: string }[] = [];
    for (let d = parseISO(from); format(d, 'yyyy-MM-dd') <= to; d = addDays(d, 1)) {
        const day = WEEK[(d.getDay() + 6) % 7];
        const date = format(d, 'yyyy-MM-dd');
        slots
            .filter((s) => s.day === day)
            .forEach((s) => dates.push({ date, startTime: s.start, endTime: s.end }));
    }
    return dates;
};

const minutesBetween = (start: string, end: string) => {
    const at = (time: string) => Number(time.slice(0, 2)) * 60 + Number(time.slice(3, 5));
    return at(end) - at(start);
};

/** The requests the ordinary create flow sends for a weekly class held in a room. */
export const toRequest = (
    c: PlannedClass,
    options: {
        instituteId: string;
        from: string;
        to: string;
        timeZone: string;
        venueId?: string;
        joinLink: string;
        clashReason?: string;
        skipHolidays: boolean;
    }
): { step1: LiveSessionStep1RequestDTO; step2: LiveSessionStep2RequestDTO } | undefined => {
    const first = datesOf(c.slots, options.from, options.to)[0];
    if (!first) return undefined;
    // The backend wants the class's own clock, labelled as UTC.
    const wire = (time: string) => `${first.date}T${time}:00.000Z`;
    return {
        step1: {
            title: c.title,
            subject: c.subject || null,
            description_html: null,
            default_meet_link: '',
            start_time: wire(first.startTime),
            last_entry_time: wire(first.endTime),
            session_end_date: options.to,
            recurrence_type: 'weekly',
            added_schedules: c.slots.map((s) => ({
                day: s.day,
                start_time: `${s.start}:00`,
                duration: String(minutesBetween(s.start, s.end)),
                link: '',
            })),
            updated_schedules: [],
            deleted_schedule_ids: [],
            institute_id: options.instituteId,
            time_zone: options.timeZone,
            skip_holidays: options.skipHolidays,
            delivery_mode: 'IN_PERSON',
            venue_id: options.venueId ?? '',
            clash_override_reason: options.clashReason,
        },
        step2: {
            session_id: '',
            access_type: 'private',
            package_session_ids: c.batchIds,
            deleted_package_session_ids: [],
            instructor_user_ids: [c.teacherId],
            join_link: options.joinLink,
            clash_override_reason: options.clashReason,
            // No messages for now: one weekly class each would mean a message per class.
            added_notification_actions: [],
            updated_notification_actions: [],
            deleted_notification_action_ids: [],
            added_fields: [],
            updated_fields: [],
            deleted_field_ids: [],
        } as unknown as LiveSessionStep2RequestDTO,
    };
};
