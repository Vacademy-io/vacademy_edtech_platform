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

export function buildMoveBody(scheduleId: string, form: MoveForm) {
    return {
        schedule_id: scheduleId,
        meeting_date: form.date,
        start_time: form.time,
        duration_minutes: Number(form.minutes),
        notify_learners: form.notify,
    };
}
