import type { CheckoutSettings, CheckoutSettingsUpdate } from './checkout-settings-api';

/**
 * The cash-on-delivery and checkout forms of the Shipping settings screen (pure): API value ↔
 * form, the problems that block Save, the PUT bodies, and the blocked-pincode list parser for
 * a pasted list or an uploaded CSV. The server checks the same limits
 * (`CommerceCheckoutSettingsService`): COD limit at most ₹5,000, staff-confirm amount at most
 * the limit, both above zero with two decimals; 1..20 open orders per phone; 0..20 refusals;
 * 1..168 hours to confirm; at most 500 six-digit pincodes not starting with 0; delivery promise
 * at most 120 characters per language; checkout hold 5..60 minutes.
 */

export const COD_MAX_CEILING = 5000;
export const MAX_BLOCKED_PINCODES = 500;
export const MAX_OPEN_ORDERS_PER_PHONE = 20;
export const MAX_REFUSALS = 20;
export const MAX_CONFIRM_HOURS = 168;
export const MAX_DISPATCH_PROMISE = 120;
export const MIN_HOLD_MINUTES = 5;
export const MAX_HOLD_MINUTES = 60;
export const DEFAULT_HOLD_MINUTES = 15;

const MONEY = /^\d{1,10}(\.\d{1,2})?$/;
const WHOLE = /^\d{1,4}$/;
export const PINCODE = /^[1-9]\d{5}$/;

// ───────────────────────── Cash on delivery ─────────────────────────

export interface CodForm {
    enabled: boolean;
    max_order_value: string;
    staff_confirm_threshold: string;
    max_open_orders_per_phone: string;
    max_refusals: string;
    confirm_within_hours: string;
    blocked_pincodes: string[];
    refund_shipping_on_rto: boolean;
}

export type CodProblem =
    | 'maxOrderValue'
    | 'maxOrderValueCeiling'
    | 'staffConfirm'
    | 'staffConfirmAboveMax'
    | 'perPhone'
    | 'refusals'
    | 'confirmHours'
    | 'pincodes';

const text = (value: number | null | undefined, fallback: number) => String(value ?? fallback);

export function codFormOf(settings: CheckoutSettings): CodForm {
    const cod = settings.cod;
    return {
        enabled: cod.enabled,
        max_order_value: text(cod.max_order_value, COD_MAX_CEILING),
        staff_confirm_threshold: text(cod.staff_confirm_threshold, 3000),
        max_open_orders_per_phone: text(cod.max_open_orders_per_phone, 2),
        max_refusals: text(cod.max_refusals, 2),
        confirm_within_hours: text(cod.confirm_within_hours, 48),
        blocked_pincodes: [...cod.blocked_pincodes].sort(),
        refund_shipping_on_rto: settings.orders.refund_shipping_on_rto,
    };
}

const money = (value: string): number | null => {
    const v = value.trim();
    return MONEY.test(v) && Number(v) > 0 ? Number(v) : null;
};

const whole = (value: string, min: number, max: number): number | null => {
    const v = value.trim();
    if (!WHOLE.test(v)) return null;
    const n = Number(v);
    return n >= min && n <= max ? n : null;
};

export function codProblems(form: CodForm): CodProblem[] {
    const problems: CodProblem[] = [];
    const max = money(form.max_order_value);
    const confirm = money(form.staff_confirm_threshold);
    if (max === null) problems.push('maxOrderValue');
    else if (max > COD_MAX_CEILING) problems.push('maxOrderValueCeiling');
    if (confirm === null) problems.push('staffConfirm');
    else if (max !== null && confirm > max) problems.push('staffConfirmAboveMax');
    if (whole(form.max_open_orders_per_phone, 1, MAX_OPEN_ORDERS_PER_PHONE) === null) problems.push('perPhone');
    if (whole(form.max_refusals, 0, MAX_REFUSALS) === null) problems.push('refusals');
    if (whole(form.confirm_within_hours, 1, MAX_CONFIRM_HOURS) === null) problems.push('confirmHours');
    if (
        form.blocked_pincodes.length > MAX_BLOCKED_PINCODES ||
        form.blocked_pincodes.some((pin) => !PINCODE.test(pin))
    ) {
        problems.push('pincodes');
    }
    return problems;
}

/** The PUT body: `cod`, `orders` and the version read; call only when there are no problems. */
export function codUpdateBody(form: CodForm, version: string | null): CheckoutSettingsUpdate {
    const body: CheckoutSettingsUpdate = {
        cod: {
            enabled: form.enabled,
            max_order_value: money(form.max_order_value),
            staff_confirm_threshold: money(form.staff_confirm_threshold),
            max_open_orders_per_phone: Number(form.max_open_orders_per_phone.trim()),
            max_refusals: Number(form.max_refusals.trim()),
            confirm_within_hours: Number(form.confirm_within_hours.trim()),
            blocked_pincodes: [...form.blocked_pincodes].sort(),
        },
        orders: { refund_shipping_on_rto: form.refund_shipping_on_rto },
    };
    if (version) body.version = version;
    return body;
}

export function codChanged(settings: CheckoutSettings, form: CodForm): boolean {
    const stored = codFormOf(settings);
    const norm = (f: CodForm) =>
        JSON.stringify({
            ...f,
            max_order_value: money(f.max_order_value) ?? f.max_order_value,
            staff_confirm_threshold: money(f.staff_confirm_threshold) ?? f.staff_confirm_threshold,
            max_open_orders_per_phone: f.max_open_orders_per_phone.trim(),
            max_refusals: f.max_refusals.trim(),
            confirm_within_hours: f.confirm_within_hours.trim(),
            blocked_pincodes: [...f.blocked_pincodes].sort(),
        });
    return norm(stored) !== norm(form);
}

// ───────────────────────── Blocked pincodes ─────────────────────────

export interface PincodeParse {
    /** Valid pincodes, de-duplicated and sorted. */
    pins: string[];
    /** Rows that hold something that is not a pincode (1-based line numbers). */
    bad: { line: number; value: string }[];
    /** How many repeated pincodes were merged. */
    duplicates: number;
    /** More than 500 distinct pincodes. */
    tooMany: boolean;
}

/**
 * A pasted list or a CSV file: pincodes separated by new lines, commas, semicolons, tabs or
 * spaces. A first line that holds no digits (a header such as "pincode") is skipped. Six digits
 * not starting with 0; anything else is reported with its line number and nothing is guessed.
 */
export function parsePincodes(input: string, existing: readonly string[] = []): PincodeParse {
    const set = new Set<string>(existing);
    const bad: PincodeParse['bad'] = [];
    let duplicates = 0;
    const lines = input.replace(/^﻿/, '').split(/\r\n|\r|\n/);
    lines.forEach((raw, index) => {
        const line = raw.trim();
        if (line === '') return;
        if (index === 0 && !/\d/.test(line)) return;
        for (const cell of line.split(/[,;\t ]+/)) {
            const value = cell.trim().replace(/^"(.*)"$/, '$1').trim();
            if (value === '') continue;
            if (!PINCODE.test(value)) {
                bad.push({ line: index + 1, value });
                continue;
            }
            if (set.has(value)) duplicates++;
            else set.add(value);
        }
    });
    const pins = [...set].sort();
    return { pins, bad, duplicates, tooMany: pins.length > MAX_BLOCKED_PINCODES };
}

/** The list as a one-column CSV for download. */
export function pincodesCsv(pins: readonly string[]): string {
    return ['pincode', ...[...pins].sort()].join('\n') + '\n';
}

// ───────────────────────── Checkout (promise + hold) ─────────────────────────

export interface CheckoutForm {
    dispatch_hi: string;
    dispatch_en: string;
    hold_minutes: string;
}

export type CheckoutProblem = 'dispatchHi' | 'dispatchEn' | 'holdMinutes';

export function checkoutFormOf(settings: CheckoutSettings): CheckoutForm {
    return {
        dispatch_hi: settings.dispatch_promise?.hi ?? '',
        dispatch_en: settings.dispatch_promise?.en ?? '',
        hold_minutes: String(settings.hold_minutes ?? DEFAULT_HOLD_MINUTES),
    };
}

export function checkoutProblems(form: CheckoutForm): CheckoutProblem[] {
    const problems: CheckoutProblem[] = [];
    if (form.dispatch_hi.trim().length > MAX_DISPATCH_PROMISE) problems.push('dispatchHi');
    if (form.dispatch_en.trim().length > MAX_DISPATCH_PROMISE) problems.push('dispatchEn');
    if (whole(form.hold_minutes, MIN_HOLD_MINUTES, MAX_HOLD_MINUTES) === null) problems.push('holdMinutes');
    return problems;
}

/** The PUT body: promise (null when both are blank), hold and the version read. */
export function checkoutUpdateBody(form: CheckoutForm, version: string | null): CheckoutSettingsUpdate {
    const hi = form.dispatch_hi.trim();
    const en = form.dispatch_en.trim();
    const body: CheckoutSettingsUpdate = {
        dispatch_promise: hi === '' && en === '' ? null : { hi, en },
        hold_minutes: Number(form.hold_minutes.trim()),
    };
    if (version) body.version = version;
    return body;
}

export function checkoutChanged(settings: CheckoutSettings, form: CheckoutForm): boolean {
    const stored = checkoutFormOf(settings);
    return (
        stored.dispatch_hi.trim() !== form.dispatch_hi.trim() ||
        stored.dispatch_en.trim() !== form.dispatch_en.trim() ||
        stored.hold_minutes.trim() !== form.hold_minutes.trim()
    );
}
