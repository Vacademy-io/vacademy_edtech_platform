/**
 * The "when should it go out?" fields for a scheduled report: one dropdown for how often (daily,
 * weekly, every 15 / 30 days, monthly… or a custom number of days), then a tidy grid of labelled
 * fields for the day, time, what the mail covers and the timezone, and a plain-words line saying
 * what each mail will contain.
 *
 * Shared by the Settings → Automations recipe form and the Manage Payments report dialog so both
 * offer the same choices and produce the same schedule (see schedule-model.ts).
 */
import { useMemo, type ReactNode } from 'react';
import { Info } from '@phosphor-icons/react';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import {
    clampDays,
    REPORT_COVERS_OPTIONS,
    type DailyCovers,
    type ReportCovers,
    type ScheduleFrequency,
} from './schedule-model';

export interface ScheduleFieldsValue {
    frequency: ScheduleFrequency;
    /** 0–23 */
    hour: number;
    dayOfWeek: string;
    /** 1–28 */
    dayOfMonth: number;
    /** 1–12, yearly only */
    month: number;
    dailyCovers: DailyCovers;
    /** 2–365, every_n_days only */
    everyDays: number;
    timezone: string;
    /** What each mail covers; `AUTO` = the natural window of the frequency. */
    covers: ReportCovers;
}

export const FREQUENCY_LABELS: Record<ScheduleFrequency, string> = {
    daily: 'Every day',
    weekly: 'Every week',
    every_n_days: 'Every N days',
    fortnightly: 'Twice a month',
    monthly: 'Every month',
    bimonthly: 'Every 2 months',
    quarterly: 'Every 3 months',
    half_yearly: 'Every 6 months',
    yearly: 'Every year',
};

/** One entry of the "how often" dropdown. `days` is set for the fixed every-N-days ones. */
interface Choice {
    value: string;
    label: string;
    frequency: ScheduleFrequency;
    days?: number;
}

const CHOICES: Choice[] = [
    { value: 'daily', label: 'Every day', frequency: 'daily' },
    { value: 'weekly', label: 'Every week', frequency: 'weekly' },
    { value: 'days:15', label: 'Every 15 days', frequency: 'every_n_days', days: 15 },
    { value: 'days:30', label: 'Every 30 days', frequency: 'every_n_days', days: 30 },
    { value: 'fortnightly', label: 'Twice a month (1st and 16th)', frequency: 'fortnightly' },
    { value: 'monthly', label: 'Every month', frequency: 'monthly' },
    { value: 'bimonthly', label: 'Every 2 months', frequency: 'bimonthly' },
    { value: 'quarterly', label: 'Every 3 months', frequency: 'quarterly' },
    { value: 'half_yearly', label: 'Every 6 months', frequency: 'half_yearly' },
    { value: 'yearly', label: 'Every year', frequency: 'yearly' },
    { value: 'custom', label: 'Custom: every N days…', frequency: 'every_n_days' },
];

const DAYS = [
    { value: 'MON', label: 'Monday' },
    { value: 'TUE', label: 'Tuesday' },
    { value: 'WED', label: 'Wednesday' },
    { value: 'THU', label: 'Thursday' },
    { value: 'FRI', label: 'Friday' },
    { value: 'SAT', label: 'Saturday' },
    { value: 'SUN', label: 'Sunday' },
];

const MONTHS = [
    'January', 'February', 'March', 'April', 'May', 'June',
    'July', 'August', 'September', 'October', 'November', 'December',
];

const COMMON_ZONES = [
    'Asia/Kolkata',
    'Asia/Dubai',
    'Asia/Singapore',
    'Asia/Karachi',
    'Asia/Dhaka',
    'Asia/Kathmandu',
    'Europe/London',
    'Europe/Paris',
    'America/New_York',
    'America/Chicago',
    'America/Los_Angeles',
    'Australia/Sydney',
    'Africa/Nairobi',
    'Africa/Lagos',
];

const ZONE_ALIASES: Record<string, string> = {
    'Asia/Calcutta': 'Asia/Kolkata',
    'Asia/Katmandu': 'Asia/Kathmandu',
    'Asia/Saigon': 'Asia/Ho_Chi_Minh',
};

/** The browser's zone first, then the common ones, then every zone the browser knows. */
export function timezoneOptions(): string[] {
    let browser = 'Asia/Kolkata';
    try {
        browser = Intl.DateTimeFormat().resolvedOptions().timeZone || browser;
    } catch {
        /* keep the default */
    }
    // Browsers still report a few zones under their old names; show the current one.
    browser = ZONE_ALIASES[browser] ?? browser;
    let all: string[] = [];
    try {
        const fn = (Intl as unknown as { supportedValuesOf?: (key: string) => string[] })
            .supportedValuesOf;
        all = fn ? fn('timeZone') : [];
    } catch {
        all = [];
    }
    return Array.from(new Set([browser, ...COMMON_ZONES, ...all.filter((z) => !ZONE_ALIASES[z])]));
}

export function hourLabel(h: number): string {
    const twelve = h % 12 === 0 ? 12 : h % 12;
    return `${twelve}:00 ${h < 12 ? 'AM' : 'PM'}`;
}

/** What period each mail covers, in words. */
export function coverText(
    frequency: ScheduleFrequency,
    dailyCovers: DailyCovers,
    everyDays = 15,
    covers: ReportCovers = 'AUTO'
): string {
    if (covers !== 'AUTO' && frequency !== 'daily') {
        const what = REPORT_COVERS_OPTIONS.find((o) => o.value === covers);
        return covers === 'ALL_TIME'
            ? 'Each mail covers everything from the very first payment up to yesterday, so the numbers keep growing.'
            : `Each mail covers the ${(what?.label ?? '').toLowerCase()} (whole calendar months), counted from the day it is sent.`;
    }
    switch (frequency) {
        case 'daily':
            return dailyCovers === 'TODAY'
                ? 'Each mail covers the day so far, so send it in the evening.'
                : 'Each mail covers the whole previous day.';
        case 'weekly':
            return 'Each mail covers the 7 days before it is sent.';
        case 'every_n_days':
            return `Sent every ${clampDays(everyDays)} days; each mail covers the ${clampDays(everyDays)} days before it.`;
        case 'fortnightly':
            return 'Sent on the 1st (covers the 16th to month end) and the 16th (covers the 1st to the 15th).';
        case 'monthly':
            return 'Each mail covers the previous calendar month.';
        case 'bimonthly':
            return 'Sent in January, March, May, July, September and November; covers the 2 months before.';
        case 'quarterly':
            return 'Sent in January, April, July and October; covers the 3 months before.';
        case 'half_yearly':
            return 'Sent in January and July; covers the 6 months before.';
        case 'yearly':
            return 'Covers the 12 months before it is sent.';
    }
}

const SELECT_CLASS =
    'w-full rounded-md border border-neutral-300 bg-white px-2 py-1.5 text-sm shadow-sm';

/** A small caption above a control, so every field in the grid reads the same way. */
function Field({
    label,
    children,
    wide = false,
}: {
    label: string;
    children: ReactNode;
    wide?: boolean;
}) {
    return (
        <div className={`flex flex-col gap-1 ${wide ? 'sm:col-span-2' : ''}`}>
            <span className="text-2xs font-medium text-neutral-600">{label}</span>
            {children}
        </div>
    );
}

interface Props {
    value: ScheduleFieldsValue;
    onChange: (patch: Partial<ScheduleFieldsValue>) => void;
    frequencies: ScheduleFrequency[];
    /** Offer "the day so far / the day before" on daily schedules. */
    showDailyCovers?: boolean;
    /** Offer a "Report covers" picker (last 2 / 3 / 6 / 12 months, all time) on non-daily schedules. */
    showCovers?: boolean;
    /** Offer a timezone picker (otherwise the schedule runs in Asia/Kolkata). */
    showTimezone?: boolean;
    /** Report types that look at a point in time (instalments due) have no period to explain. */
    hideCoverText?: boolean;
    /** The dialog already titles this step "How often?", so it hides the field's own label. */
    hideLabel?: boolean;
    /** Replaces the period sentence (instalments due describes "as of the day it is sent"). */
    coverTextOverride?: string;
}

export function ScheduleFields({
    value,
    onChange,
    frequencies,
    showDailyCovers = false,
    showCovers = false,
    showTimezone = false,
    hideCoverText = false,
    hideLabel = false,
    coverTextOverride,
}: Props) {
    const zones = useMemo(timezoneOptions, []);
    const f = value.frequency;
    const usesDayOfMonth = ['monthly', 'bimonthly', 'quarterly', 'half_yearly', 'yearly'].includes(f);

    const choices = CHOICES.filter((c) => frequencies.includes(c.frequency));
    // Which dropdown entry is showing: an every-N-days schedule that is not 15 or 30 is "custom".
    const selectedValue =
        f === 'every_n_days'
            ? (choices.find((c) => c.days === value.everyDays)?.value ?? 'custom')
            : f;

    const pick = (v: string) => {
        const c = choices.find((x) => x.value === v);
        if (!c) return;
        if (c.frequency === 'every_n_days') {
            onChange({
                frequency: 'every_n_days',
                everyDays: c.days ?? (selectedValue === 'custom' ? value.everyDays : 40),
            });
        } else {
            onChange({ frequency: c.frequency });
        }
    };

    return (
        <div className="flex flex-col gap-3">
            {!hideLabel && (
                <Label className="text-xs font-medium text-neutral-700">How often?</Label>
            )}
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <Field label="Frequency" wide>
                    <select
                        className={SELECT_CLASS}
                        value={selectedValue}
                        onChange={(e) => pick(e.target.value)}
                    >
                        {choices.map((c) => (
                            <option key={c.value} value={c.value}>
                                {c.label}
                            </option>
                        ))}
                    </select>
                </Field>

                {selectedValue === 'custom' && (
                    <Field label="Number of days (2–365)">
                        <Input
                            type="number"
                            min={2}
                            max={365}
                            value={value.everyDays}
                            onChange={(e) => onChange({ everyDays: Number(e.target.value) })}
                            onBlur={() => onChange({ everyDays: clampDays(value.everyDays) })}
                        />
                    </Field>
                )}

                {f === 'weekly' && (
                    <Field label="Day of the week">
                        <select
                            className={SELECT_CLASS}
                            value={value.dayOfWeek}
                            onChange={(e) => onChange({ dayOfWeek: e.target.value })}
                        >
                            {DAYS.map((d) => (
                                <option key={d.value} value={d.value}>
                                    {d.label}
                                </option>
                            ))}
                        </select>
                    </Field>
                )}

                {usesDayOfMonth && (
                    <Field label="Day of the month">
                        <select
                            className={SELECT_CLASS}
                            value={value.dayOfMonth}
                            onChange={(e) => onChange({ dayOfMonth: Number(e.target.value) })}
                        >
                            {Array.from({ length: 28 }, (_, i) => i + 1).map((d) => (
                                <option key={d} value={d}>
                                    {d}
                                </option>
                            ))}
                        </select>
                    </Field>
                )}

                {f === 'yearly' && (
                    <Field label="Month">
                        <select
                            className={SELECT_CLASS}
                            value={value.month}
                            onChange={(e) => onChange({ month: Number(e.target.value) })}
                        >
                            {MONTHS.map((m, i) => (
                                <option key={m} value={i + 1}>
                                    {m}
                                </option>
                            ))}
                        </select>
                    </Field>
                )}

                <Field label="Send at">
                    <select
                        className={SELECT_CLASS}
                        value={value.hour}
                        onChange={(e) => onChange({ hour: Number(e.target.value) })}
                    >
                        {Array.from({ length: 24 }, (_, i) => i).map((h) => (
                            <option key={h} value={h}>
                                {hourLabel(h)}
                            </option>
                        ))}
                    </select>
                </Field>

                {showDailyCovers && f === 'daily' && (
                    <Field label="Each mail covers">
                        <select
                            className={SELECT_CLASS}
                            value={value.dailyCovers}
                            onChange={(e) => onChange({ dailyCovers: e.target.value as DailyCovers })}
                        >
                            <option value="PREVIOUS_DAY">Yesterday (send in the morning)</option>
                            <option value="TODAY">Today so far (send in the evening)</option>
                        </select>
                    </Field>
                )}

                {showCovers && f !== 'daily' && (
                    <Field label="Report covers" wide>
                        <select
                            className={SELECT_CLASS}
                            value={value.covers}
                            onChange={(e) => onChange({ covers: e.target.value as ReportCovers })}
                        >
                            <option value="AUTO">Usual for this schedule</option>
                            {REPORT_COVERS_OPTIONS.map((o) => (
                                <option key={o.value} value={o.value}>
                                    {o.label}
                                </option>
                            ))}
                        </select>
                    </Field>
                )}

                {showTimezone && (
                    <Field label="Timezone" wide>
                        <select
                            className={SELECT_CLASS}
                            value={value.timezone}
                            onChange={(e) => onChange({ timezone: e.target.value })}
                        >
                            {zones.map((z) => (
                                <option key={z} value={z}>
                                    {z}
                                </option>
                            ))}
                        </select>
                    </Field>
                )}
            </div>

            {(!hideCoverText || coverTextOverride) && (
                <p className="flex items-start gap-1.5 rounded-md bg-neutral-50 p-2 text-2xs text-neutral-600">
                    <Info size={14} className="mt-px shrink-0 text-neutral-400" />
                    {coverTextOverride ?? coverText(f, value.dailyCovers, value.everyDays, value.covers)}
                </p>
            )}
        </div>
    );
}
