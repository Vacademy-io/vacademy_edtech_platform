/**
 * A teacher's dashboard shows their own lectures, not every lecture of the institute.
 *
 * "Own" comes from the timetable, which lists the classes a person is the teacher of. When it
 * names none in the window (an institute that does not put teachers on its classes, or a
 * teacher with nothing scheduled) the institute's list is kept, exactly as before.
 */
export interface OwnClass {
    scheduleId: string;
    /** yyyy-MM-dd */
    date: string;
}

export interface SessionDayLike<S extends { schedule_id: string }> {
    date: string;
    sessions: S[];
}

/** How many days ahead a teacher's own classes are read (the timetable allows 62). */
export const OWN_CLASSES_WINDOW_DAYS = 31;

export const localDayKey = (d: Date): string =>
    `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;

/** The days with only the teacher's own classes; days left with none are dropped. */
export function keepOwnClasses<S extends { schedule_id: string }, D extends SessionDayLike<S>>(
    days: D[] | undefined,
    own: OwnClass[] | undefined
): D[] | undefined {
    if (!days || !own || own.length === 0) return days;
    const ids = new Set(own.map((c) => c.scheduleId));
    return days
        .map((day) => ({ ...day, sessions: day.sessions.filter((s) => ids.has(s.schedule_id)) }))
        .filter((day) => day.sessions.length > 0);
}

/** The teacher's own classes dated today, or undefined when the timetable names none at all. */
export function ownClassesToday(own: OwnClass[] | undefined, today: string): number | undefined {
    if (!own || own.length === 0) return undefined;
    return own.filter((c) => c.date === today).length;
}
