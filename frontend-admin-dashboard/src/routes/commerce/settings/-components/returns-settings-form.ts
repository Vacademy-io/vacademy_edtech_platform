import { RETURN_REASONS } from '@/routes/commerce/orders/-shared/order-types';
import type {
    CheckoutSettingsUpdate,
    LocaleTexts,
    ReturnPolicy,
    ReturnReason,
    ReturnShippingPayer,
} from './checkout-settings-api';

/**
 * The Returns settings form (pure): API value ↔ form, the problems that block Save, and the
 * PUT body. The server checks the same limits (window 0..365, text ≤ 2,000 per language);
 * "at least one reason when returns are on" is a screen rule only.
 */

export const MAX_WINDOW_DAYS = 365;
export const MAX_POLICY_TEXT = 2000;
export const POLICY_LOCALES = ['hi', 'en'] as const;
export type PolicyLocale = (typeof POLICY_LOCALES)[number];

export interface ReturnsForm {
    /** Typed text; a whole number 0..365 is valid. */
    window_days: string;
    allowed_reasons: ReturnReason[];
    photo_required: boolean;
    return_shipping_paid_by: ReturnShippingPayer;
    policy_text: LocaleTexts;
}

export type ReturnsProblem = 'windowDays' | 'reasons' | 'textHi' | 'textEn';

/** The reasons in the fixed order of the list, without duplicates or unknown values. */
const ordered = (reasons: readonly string[]): ReturnReason[] =>
    RETURN_REASONS.filter((reason) => reasons.includes(reason));

export function formOf(policy: ReturnPolicy): ReturnsForm {
    return {
        window_days: String(policy.window_days),
        allowed_reasons: ordered(policy.allowed_reasons),
        photo_required: policy.photo_required,
        return_shipping_paid_by: policy.return_shipping_paid_by,
        policy_text: { hi: policy.policy_text.hi, en: policy.policy_text.en },
    };
}

/** The window as a number, or null when the text is not a whole number 0..365. */
export function windowDaysOf(form: ReturnsForm): number | null {
    const text = form.window_days.trim();
    if (!/^\d{1,3}$/.test(text)) return null;
    const days = Number(text);
    return days <= MAX_WINDOW_DAYS ? days : null;
}

export function returnsProblems(form: ReturnsForm): ReturnsProblem[] {
    const problems: ReturnsProblem[] = [];
    const days = windowDaysOf(form);
    if (days === null) problems.push('windowDays');
    if (days !== null && days > 0 && ordered(form.allowed_reasons).length === 0) problems.push('reasons');
    if (form.policy_text.hi.trim().length > MAX_POLICY_TEXT) problems.push('textHi');
    if (form.policy_text.en.trim().length > MAX_POLICY_TEXT) problems.push('textEn');
    return problems;
}

/** The policy the form would store; call only when there are no problems. */
export function policyOf(form: ReturnsForm): ReturnPolicy {
    return {
        window_days: windowDaysOf(form) ?? 0,
        allowed_reasons: ordered(form.allowed_reasons),
        photo_required: form.photo_required,
        return_shipping_paid_by: form.return_shipping_paid_by,
        policy_text: { hi: form.policy_text.hi.trim(), en: form.policy_text.en.trim() },
    };
}

/** Whether saving the form would change the stored policy. */
export function returnsChanged(stored: ReturnPolicy, form: ReturnsForm): boolean {
    if (windowDaysOf(form) === null) return true;
    const next = policyOf(form);
    return (
        next.window_days !== stored.window_days ||
        next.photo_required !== stored.photo_required ||
        next.return_shipping_paid_by !== stored.return_shipping_paid_by ||
        next.policy_text.hi !== stored.policy_text.hi ||
        next.policy_text.en !== stored.policy_text.en ||
        next.allowed_reasons.join(',') !== ordered(stored.allowed_reasons).join(',')
    );
}

/** The PUT body: only the `returns` key and, when the server sent one, the `version` it was read at. */
export function returnsUpdateBody(form: ReturnsForm, version: string | null): CheckoutSettingsUpdate {
    const body: CheckoutSettingsUpdate = { returns: policyOf(form) };
    if (version) body.version = version;
    return body;
}

export function toggleReason(form: ReturnsForm, reason: ReturnReason, on: boolean): ReturnsForm {
    const rest = form.allowed_reasons.filter((item) => item !== reason);
    return { ...form, allowed_reasons: ordered(on ? [...rest, reason] : rest) };
}
