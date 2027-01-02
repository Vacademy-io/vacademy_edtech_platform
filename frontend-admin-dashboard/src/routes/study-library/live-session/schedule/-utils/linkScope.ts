/**
 * "Where do you want to apply this change?" for a class link in the edit form.
 *
 * A weekly class is stored as one entry per time slot of a weekday, and a slot's link covers every
 * upcoming date of it. So the scope is a question about slots: just the one that was edited, or
 * every slot of that weekday. The choice used to be sent along with the request and nothing read
 * it, which made "all sessions on this day" behave like "only this session".
 */

export type LinkScope =
    | 'ONLY_THIS'
    | 'ALL_FUTURE'
    | 'CURRENT_DAY_ALL_SESSIONS'
    | 'ALL_FUTURE_ALL_SESSIONS';

export interface ScopedSession {
    id?: string;
    link?: string | null;
}

export interface ScopedDay<S extends ScopedSession = ScopedSession> {
    day: string;
    isSelect: boolean;
    sessions: S[];
}

export interface ChangedLinkSlot {
    dayIndex: number;
    sessionIndex: number;
}

/** The first existing slot whose link differs from what was loaded, or null. */
export function findChangedLinkSlot(
    current: ScopedDay[] | undefined,
    original: ScopedDay[] | undefined
): ChangedLinkSlot | null {
    if (!current || !original) return null;
    const originalLinks = new Map<string, string>();
    original.forEach((d) => {
        if (!d.isSelect) return;
        d.sessions.forEach((s) => {
            if (s.id) originalLinks.set(s.id, s.link ?? '');
        });
    });
    for (let dayIndex = 0; dayIndex < current.length; dayIndex++) {
        const day = current[dayIndex];
        if (!day?.isSelect) continue;
        for (let sessionIndex = 0; sessionIndex < day.sessions.length; sessionIndex++) {
            const s = day.sessions[sessionIndex];
            if (s?.id && originalLinks.has(s.id) && originalLinks.get(s.id) !== (s.link ?? '')) {
                return { dayIndex, sessionIndex };
            }
        }
    }
    return null;
}

/**
 * Applies the chosen scope: the edited slot's link is copied to every other slot of the same
 * weekday when the scope says "all sessions", and nothing else is touched. Returns a new array.
 */
export function applyLinkScope<D extends ScopedDay>(
    schedule: D[],
    scope: LinkScope,
    slot: ChangedLinkSlot | null
): D[] {
    if (!slot || (scope !== 'CURRENT_DAY_ALL_SESSIONS' && scope !== 'ALL_FUTURE_ALL_SESSIONS')) {
        return schedule;
    }
    const source = schedule[slot.dayIndex]?.sessions?.[slot.sessionIndex];
    if (!source) return schedule;
    const link = source.link ?? '';
    return schedule.map((day, dayIndex) =>
        dayIndex === slot.dayIndex
            ? { ...day, sessions: day.sessions.map((s) => ({ ...s, link })) }
            : day
    );
}
