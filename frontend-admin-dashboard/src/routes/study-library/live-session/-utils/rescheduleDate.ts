/**
 * Moving ONE date of a recurring class: the form's starting values, the check before saving, and
 * the request body. Kept apart from the dialog so it can be tested without rendering anything.
 */

export interface MoveForm {
    date: string; // yyyy-MM-dd
    time: string; // HH:mm
    minutes: string;
    notify: boolean;
}

export interface CurrentSlot {
    meeting_date: string;
    start_time: string;
    last_entry_time: string;
}

/** HH:mm from "09:00:00", "09:00" or "2026-12-16T09:00:00+05:30". */
export function clockOf(value: string | null | undefined): string {
    if (!value) return '';
    const afterT = value.includes('T') ? (value.split('T')[1] ?? '') : value;
    return afterT.slice(0, 5);
}

function toMinutes(clock: string): number {
    const [h, m] = clock.split(':').map(Number);
    return (h ?? 0) * 60 + (m ?? 0);
}

export function defaultsFor(slot: CurrentSlot): MoveForm {
    const start = clockOf(slot.start_time);
    const end = clockOf(slot.last_entry_time);
    const length = end && start ? toMinutes(end) - toMinutes(start) : 0;
    return {
        date: (slot.meeting_date ?? '').slice(0, 10),
        time: start,
        minutes: String(length > 0 ? length : 30),
        notify: false,
    };
}

export type MoveProblem = 'missing' | 'length' | 'same';

/**
 * Null when the form can be sent. The server still checks that the new time has not passed.
 * `allowSame` is for a cancelled date: bringing it back at its own time is a real change.
 */
export function checkMove(
    form: MoveForm,
    current: CurrentSlot,
    options: { allowSame?: boolean } = {}
): MoveProblem | null {
    if (!form.date || !form.time) return 'missing';
    const minutes = Number(form.minutes);
    if (!Number.isFinite(minutes) || minutes <= 0) return 'length';
    if (options.allowSame) return null;
    const was = defaultsFor(current);
    if (form.date === was.date && form.time === was.time && form.minutes === was.minutes) {
        return 'same';
    }
    return null;
}

/**
 * Starting values for bringing back a cancelled date: its own time and length, and its own date
 * only while that is still ahead. A date that has gone by starts empty so a new one gets picked.
 */
export function cancelledDefaultsFor(slot: CurrentSlot, past: boolean): MoveForm {
    const form = defaultsFor(slot);
    return past ? { ...form, date: '' } : form;
}

/** What to do about a class already at the new time (the dialog's clash step). Empty = nothing asked. */
export interface MoveChoice {
    /** Use the meeting room of this other class's date, so the teacher runs one room. */
    joinScheduleId?: string;
    /** Only where the institute stops double bookings: an admin's reason to keep a separate room. */
    clashOverrideReason?: string;
}

export function buildMoveBody(scheduleId: string, form: MoveForm, choice: MoveChoice = {}) {
    const reason = choice.clashOverrideReason?.trim();
    return {
        schedule_id: scheduleId,
        meeting_date: form.date,
        start_time: form.time,
        duration_minutes: Number(form.minutes),
        notify_learners: form.notify,
        ...(choice.joinScheduleId ? { join_schedule_id: choice.joinScheduleId } : {}),
        ...(reason ? { clash_override_reason: reason } : {}),
    };
}

/** One class already at the new time, as the clash step lists it. */
export interface ClashingClass {
    scheduleId: string;
    title: string;
    start: string;
    end: string;
    /** The teachers and batches it shares with the class being moved. */
    shared: string[];
    canShareRoom: boolean;
}

interface ClashLike {
    resource: { name: string | null };
    otherScheduleId: string;
    otherTitle: string;
    otherStartTime: string;
    otherEndTime: string | null;
}

/** The clashes grouped by the other class, in the order the server listed them. */
export function clashingClasses(
    clashes: ClashLike[],
    shareableScheduleIds: string[] = []
): ClashingClass[] {
    const byId = new Map<string, ClashingClass>();
    for (const c of clashes) {
        const found = byId.get(c.otherScheduleId);
        if (found) {
            if (c.resource.name && !found.shared.includes(c.resource.name))
                found.shared.push(c.resource.name);
            continue;
        }
        byId.set(c.otherScheduleId, {
            scheduleId: c.otherScheduleId,
            title: c.otherTitle,
            start: clockOf(c.otherStartTime),
            end: clockOf(c.otherEndTime),
            shared: c.resource.name ? [c.resource.name] : [],
            canShareRoom: shareableScheduleIds.includes(c.otherScheduleId),
        });
    }
    return [...byId.values()];
}
