/**
 * The "when should it go out?" fields for a scheduled report: quick choices (daily, weekly, every
 * 15 / 30 days, monthly…) or a custom number of days, then which day and hour, (optionally) the
 * timezone, and a plain-words line saying what period each mail covers.
 *
 * Shared by the Settings → Automations recipe form and the Manage Payments report dialog so both
 * offer the same choices and produce the same schedule (see schedule-model.ts).
 */
import { useMemo } from 'react';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { cn } from '@/lib/utils';
import { clampDays, type DailyCovers, type ScheduleFrequency } from './schedule-model';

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
}

export const FREQUENCY_LABELS: Record<ScheduleFrequency, string> = {
    daily: 'Every day',
    weekly: 'Every week',
    every_n_days: 'Every N days',
    fortnightly: 'Twice a month',
    monthly: 'Every month',
    quarterly: 'Every 3 months',
    half_yearly: 'Every 6 months',
    yearly: 'Every year',
};

/** One-tap choices. `days` is set only for the "every N days" ones. */
interface Preset {
    label: string;
    frequency: ScheduleFrequency;
    days?: number;
}

const PRESETS: Preset[] = [
    { label: 'Daily', frequency: 'daily' },
    { label: 'Weekly', frequency: 'weekly' },
    { label: '15 days', frequency: 'every_n_days', days: 15 },
    { label: '30 days', frequency: 'every_n_days', days: 30 },
    { label: 'Twice a month', frequency: 'fortnightly' },
    { label: 'Monthly', frequency: 'monthly' },
    { label: '3 months', frequency: 'quarterly' },
    { label: '6 months', frequency: 'half_yearly' },
    { label: 'Yearly', frequency: 'yearly' },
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
    everyDays = 15
): string {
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
        case 'quarterly':
            return 'Sent in January, April, July and October; covers the 3 months before.';
        case 'half_yearly':
            return 'Sent in January and July; covers the 6 months before.';
        case 'yearly':
            return 'Covers the 12 months before it is sent.';
    }
}

const SELECT_CLASS =
    'rounded-md border border-neutral-300 bg-white px-2 py-1.5 text-sm shadow-sm';

interface Props {
    value: ScheduleFieldsValue;
    onChange: (patch: Partial<ScheduleFieldsValue>) => void;
    frequencies: ScheduleFrequency[];
    /** Offer "the day so far / the day before" on daily schedules. */
    showDailyCovers?: boolean;
    /** Offer a timezone picker (otherwise the schedule runs in Asia/Kolkata). */
    showTimezone?: boolean;
    /** Report types that look at a point in time (instalments due) have no period to explain. */
    hideCoverText?: boolean;
    /** The dialog already titles this step "How often?", so it hides the field's own label. */
    hideLabel?: boolean;
}

export function ScheduleFields({
    value,
    onChange,
    frequencies,
    showDailyCovers = false,
    showTimezone = false,
    hideCoverText = false,
    hideLabel = false,
}: Props) {
    const zones = useMemo(timezoneOptions, []);
    const f = value.frequency;
    const usesDayOfMonth = ['monthly', 'quarterly', 'half_yearly', 'yearly'].includes(f);

    const presets = PRESETS.filter((p) => frequencies.includes(p.frequency));
    const isPresetActive = (p: Preset) =>
        p.frequency === f && (p.frequency !== 'every_n_days' || p.days === value.everyDays);
    const customActive = f === 'every_n_days' && !PRESETS.some((p) => isPresetActive(p));
    const canCustom = frequencies.includes('every_n_days');

    const chip = (active: boolean) =>
        cn(
            'rounded-full border px-3 py-1 text-caption transition-colors',
            active
                ? 'border-primary-500 bg-primary-50 font-semibold text-primary-600'
                : 'border-neutral-300 bg-white text-neutral-600 hover:border-primary-300'
        );

    return (
        <div className="flex flex-col gap-2">
            {!hideLabel && (
                <Label className="text-xs font-medium text-neutral-700">How often?</Label>
            )}
            <div className="flex flex-wrap gap-2">
                {presets.map((p) => (
                    <button
                        key={p.label}
                        type="button"
                        className={chip(isPresetActive(p))}
                        onClick={() =>
                            onChange({
                                frequency: p.frequency,
                                ...(p.days ? { everyDays: p.days } : {}),
                            })
                        }
                    >
                        {p.label}
                    </button>
                ))}
                {canCustom && (
                    <button
                        type="button"
                        className={chip(customActive)}
                        onClick={() =>
                            onChange({
                                frequency: 'every_n_days',
                                everyDays: customActive ? value.everyDays : 40,
                            })
                        }
                    >
                        Custom days
                    </button>
                )}
            </div>

            <div className="flex flex-wrap items-center gap-2 text-sm">
                {f === 'every_n_days' && (
                    <>
                        <span className="text-neutral-600">Every</span>
                        <Input
                            type="number"
                            min={2}
                            max={365}
                            className="w-20"
                            value={value.everyDays}
                            onChange={(e) => onChange({ everyDays: Number(e.target.value) })}
                            onBlur={() => onChange({ everyDays: clampDays(value.everyDays) })}
                        />
                        <span className="text-neutral-600">days</span>
                    </>
                )}
                {f === 'weekly' && (
                    <>
                        <span className="text-neutral-600">On</span>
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
                    </>
                )}
                {f === 'fortnightly' && <span className="text-neutral-600">On the 1st and 16th</span>}
                {usesDayOfMonth && (
                    <>
                        <span className="text-neutral-600">On day</span>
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
                    </>
                )}
                {f === 'yearly' && (
                    <>
                        <span className="text-neutral-600">of</span>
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
                    </>
                )}
                <span className="text-neutral-600">{f === 'every_n_days' ? 'at' : 'At'}</span>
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
            </div>

            {showDailyCovers && f === 'daily' && (
                <div className="flex flex-wrap items-center gap-2 text-sm">
                    <span className="text-neutral-600">Covers</span>
                    <select
                        className={SELECT_CLASS}
                        value={value.dailyCovers}
                        onChange={(e) => onChange({ dailyCovers: e.target.value as DailyCovers })}
                    >
                        <option value="PREVIOUS_DAY">Yesterday (send in the morning)</option>
                        <option value="TODAY">Today so far (send in the evening)</option>
                    </select>
                </div>
            )}

            {showTimezone && (
                <div className="flex flex-wrap items-center gap-2 text-sm">
                    <span className="text-neutral-600">Timezone</span>
                    <select
                        className={`${SELECT_CLASS} w-full sm:w-auto sm:max-w-xs`}
                        value={value.timezone}
                        onChange={(e) => onChange({ timezone: e.target.value })}
                    >
                        {zones.map((z) => (
                            <option key={z} value={z}>
                                {z}
                            </option>
                        ))}
                    </select>
                </div>
            )}

            {!hideCoverText && (
                <p className="text-2xs text-neutral-400">
                    {coverText(f, value.dailyCovers, value.everyDays)}
                </p>
            )}
        </div>
    );
}
