/**
 * Settings → Absence follow-up: what gets saved. The whole loaded `data` object is saved back, so
 * keys this screen does not show (pilot_user_ids, anything newer) are never dropped.
 */
import {
    ABSENCE_MESSAGE_KEYS,
    type AbsenceMessageKey,
    type AbsenceSettings,
} from '@/services/absence-followup';
import { messagesToSave } from '../payment-reminders/fee-reminder-wording';

export const clampInt = (value: unknown, lo: number, hi: number, fallback: number): number => {
    const n = Number(value);
    if (!Number.isFinite(n)) return fallback;
    return Math.max(lo, Math.min(hi, Math.round(n)));
};

/** Adds or removes stage `n`, keeping the list sorted and unique. */
export const toggleStage = (stages: number[], n: number, on: boolean): number[] =>
    Array.from(new Set(on ? [...stages, n] : stages.filter((s) => s !== n))).sort((a, b) => a - b);

export function settingsToSave(
    s: AbsenceSettings,
    wording: Partial<Record<AbsenceMessageKey, string>>,
    defaults: Record<string, string>,
    today: string
): AbsenceSettings {
    const max = clampInt(s.max_stage, 1, 10, 4);
    const within = (list: number[]) =>
        list.filter((n) => Number.isInteger(n) && n >= 1 && n <= max);
    return {
        ...s,
        // Switched on with no start day: count from today, so old absences do not flood staff.
        count_from: s.count_from || (s.enabled ? today : null),
        max_stage: max,
        student_message_stages: within(s.student_message_stages),
        student_reminder_stages: within(s.student_reminder_stages),
        staff_alert_stages: within(s.staff_alert_stages),
        minutes_before: clampInt(s.minutes_before, 5, 240, 30),
        risk_after_days: clampInt(s.risk_after_days, 0, 120, 14),
        risk_action: s.risk_action === 'AUTO' ? 'AUTO' : 'ALERT',
        messages: messagesToSave(wording, defaults, s.messages, ABSENCE_MESSAGE_KEYS),
    };
}
