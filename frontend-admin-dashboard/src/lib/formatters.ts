/**
 * Locale-aware formatting helpers (Intl.*), driven by the active UI locale.
 *
 * Phase 0 of internationalization: these exist so new code (and later
 * call-site sweeps) format dates/numbers/currency per the user's language
 * instead of hardcoding en-US conventions. No existing call sites have been
 * migrated yet — adopt incrementally.
 */
import { getCurrencyDecimals } from '@/constants/currencies';
import { DEFAULT_LOCALE, normalizeLocale, type SupportedLocale } from '@/i18n/locales';
import { useLanguageStore } from '@/stores/localization/useLanguageStore';

/** The user's active UI locale (safe to call anywhere, including non-React code). */
export function getActiveLocale(): SupportedLocale {
    try {
        return normalizeLocale(useLanguageStore.getState().locale);
    } catch {
        return DEFAULT_LOCALE;
    }
}

/**
 * The locale dates are written in. English is day first ("16 Jul 2026"), as everywhere the
 * platform is used; plain `en` would give the American "Jul 16, 2026". Indian English and not
 * British, which would put times on the 24-hour clock.
 */
function getDateLocale(): string {
    const locale = getActiveLocale();
    return locale === 'en' ? 'en-IN' : locale;
}

/** "5:30 pm" is written "5:30 PM", like every other time in the app. */
const capitalDayPeriod = (text: string) => text.replace(/\b[ap]m\b/g, (mark) => mark.toUpperCase());

type DateInput = Date | string | number;

function toDate(value: DateInput): Date | null {
    const date = value instanceof Date ? value : new Date(value);
    return Number.isNaN(date.getTime()) ? null : date;
}

/** e.g. en: "16 Jul 2026" · hi: "16 जुल॰ 2026" · ar: "١٦ يوليو ٢٠٢٦" */
export function formatDate(value: DateInput, options?: Intl.DateTimeFormatOptions): string {
    const date = toDate(value);
    if (!date) return '';
    return new Intl.DateTimeFormat(getDateLocale(), {
        day: 'numeric',
        month: 'short',
        year: 'numeric',
        ...options,
    }).format(date);
}

/** Date + time, e.g. "16 Jul 2026, 5:30 PM" in the active locale. */
export function formatDateTime(value: DateInput, options?: Intl.DateTimeFormatOptions): string {
    const date = toDate(value);
    if (!date) return '';
    return capitalDayPeriod(
        new Intl.DateTimeFormat(getDateLocale(), {
            day: 'numeric',
            month: 'short',
            year: 'numeric',
            hour: 'numeric',
            minute: '2-digit',
            ...options,
        }).format(date)
    );
}

/** A time of day, e.g. "5:30 PM" in the active locale. */
export function formatTime(value: DateInput, options?: Intl.DateTimeFormatOptions): string {
    const date = toDate(value);
    if (!date) return '';
    return capitalDayPeriod(
        new Intl.DateTimeFormat(getDateLocale(), {
            hour: 'numeric',
            minute: '2-digit',
            ...options,
        }).format(date)
    );
}

/** A plain day from an API ("2026-12-01") as a local date, so no timezone moves it by a day. */
function parseDay(day: string): Date | null {
    const [y, m, d] = day.slice(0, 10).split('-').map(Number);
    return y && m && d ? new Date(y, m - 1, d) : null;
}

/** A plain day for people: "2026-12-01" is "1 Dec 2026", or "1 Dec" with `short`. */
export function formatDay(day: string | null | undefined, { short = false } = {}): string {
    const date = day ? parseDay(day) : null;
    if (!date) return '';
    return formatDate(date, short ? { year: undefined } : undefined);
}

const asDay = (day: string | Date | undefined): Date | null =>
    day instanceof Date ? day : day ? parseDay(day) : null;

/** Two days as one range: "1 – 30 Dec 2026". */
export function formatDayRange(
    from: string | Date | undefined,
    to: string | Date | undefined
): string {
    const start = asDay(from);
    const end = asDay(to);
    if (!start || !end) return '';
    return new Intl.DateTimeFormat(getDateLocale(), {
        day: 'numeric',
        month: 'short',
        year: 'numeric',
    }).formatRange(start, end);
}

const RELATIVE_UNITS: Array<{ unit: Intl.RelativeTimeFormatUnit; ms: number }> = [
    { unit: 'year', ms: 365 * 24 * 60 * 60 * 1000 },
    { unit: 'month', ms: 30 * 24 * 60 * 60 * 1000 },
    { unit: 'week', ms: 7 * 24 * 60 * 60 * 1000 },
    { unit: 'day', ms: 24 * 60 * 60 * 1000 },
    { unit: 'hour', ms: 60 * 60 * 1000 },
    { unit: 'minute', ms: 60 * 1000 },
];

/**
 * Relative time in the active locale, e.g. "3 days ago" / "in 2 hours"
 * (hi: "3 दिन पहले"). `base` defaults to now.
 */
export function formatRelative(value: DateInput, base: DateInput = Date.now()): string {
    const date = toDate(value);
    const baseDate = toDate(base);
    if (!date || !baseDate) return '';

    const diffMs = date.getTime() - baseDate.getTime();
    const rtf = new Intl.RelativeTimeFormat(getActiveLocale(), { numeric: 'auto' });

    for (const { unit, ms } of RELATIVE_UNITS) {
        if (Math.abs(diffMs) >= ms) {
            return rtf.format(Math.trunc(diffMs / ms), unit);
        }
    }
    return rtf.format(Math.trunc(diffMs / 1000), 'second');
}

/** English groups digits the way this person's browser does: 12,34,567 in India, 1,234,567 in the US. */
function getNumberLocale(): string {
    const locale = getActiveLocale();
    const own = typeof navigator === 'undefined' ? '' : navigator.language;
    return locale === 'en' && own.startsWith('en-') ? own : locale;
}

/** Locale-aware number, e.g. en-style 1,234,567.89 vs hi-style 12,34,567.89. */
export function formatNumber(value: number, options?: Intl.NumberFormatOptions): string {
    if (!Number.isFinite(value)) return '';
    return new Intl.NumberFormat(getNumberLocale(), options).format(value);
}

/** How many leads, lists or sessions there are. In English always in lakhs: 1,23,456. */
export function formatCount(value: number): string {
    if (!Number.isFinite(value)) return '';
    const locale = getActiveLocale();
    return new Intl.NumberFormat(locale === 'en' ? 'en-IN' : locale).format(value);
}

/** Formats a FRACTION as a percentage: 0.42 → "42%". */
export function formatPercent(value: number, options?: Intl.NumberFormatOptions): string {
    if (!Number.isFinite(value)) return '';
    return new Intl.NumberFormat(getActiveLocale(), {
        style: 'percent',
        maximumFractionDigits: 1,
        ...options,
    }).format(value);
}

/**
 * Currency in the active locale, honouring the platform's per-currency
 * minor-unit decimals (src/constants/currencies.ts — e.g. JPY has 0).
 */
export function formatCurrency(
    amount: number,
    currencyCode: string,
    options?: Intl.NumberFormatOptions
): string {
    if (!Number.isFinite(amount)) return '';
    const decimals = getCurrencyDecimals(currencyCode);
    const locale = getActiveLocale();
    try {
        // Rupees read in lakhs and crores: ₹1,42,41,000, not ₹14,241,000.
        return new Intl.NumberFormat(currencyCode === 'INR' && locale === 'en' ? 'en-IN' : locale, {
            style: 'currency',
            currency: currencyCode,
            minimumFractionDigits: decimals,
            maximumFractionDigits: decimals,
            ...options,
        }).format(amount);
    } catch {
        // Unknown/invalid ISO code — degrade to "CODE 1,234.56" instead of throwing.
        return `${currencyCode} ${formatNumber(amount, {
            minimumFractionDigits: decimals,
            maximumFractionDigits: decimals,
        })}`;
    }
}

/** Names and short forms that keep their own spelling inside a sentence. */
const SPELLED: Record<string, string> = {
    ads: 'Ads',
    ai: 'AI',
    api: 'API',
    bba: 'BBA',
    bca: 'BCA',
    cbse: 'CBSE',
    cpc: 'CPC',
    crm: 'CRM',
    csv: 'CSV',
    emi: 'EMI',
    erp: 'ERP',
    facebook: 'Facebook',
    faq: 'FAQ',
    google: 'Google',
    gst: 'GST',
    icse: 'ICSE',
    id: 'ID',
    imps: 'IMPS',
    instagram: 'Instagram',
    ivr: 'IVR',
    jee: 'JEE',
    kyc: 'KYC',
    linkedin: 'LinkedIn',
    lms: 'LMS',
    mba: 'MBA',
    mca: 'MCA',
    mcq: 'MCQ',
    neet: 'NEET',
    neft: 'NEFT',
    otp: 'OTP',
    pdf: 'PDF',
    phd: 'PhD',
    ppc: 'PPC',
    qr: 'QR',
    rtgs: 'RTGS',
    seo: 'SEO',
    sla: 'SLA',
    sms: 'SMS',
    tat: 'TAT',
    tds: 'TDS',
    upi: 'UPI',
    upsc: 'UPSC',
    url: 'URL',
    utm: 'UTM',
    whatsapp: 'WhatsApp',
    youtube: 'YouTube',
    zoho: 'Zoho',
    zoom: 'Zoom',
};

/**
 * A code from the server as people read it: "WALK_IN" is "Walk in", "GOOGLE_ADS" is
 * "Google Ads". Text that is not a code ("Class 10 – A", "2026-12-01") comes back as it is.
 * Only for fields that hold codes: a name typed in capitals looks just like one.
 */
export function codeToWords(code: string | null | undefined): string {
    const text = (code ?? '').trim();
    if (!/[a-z]/i.test(text)) return text;
    if (!/^[A-Z0-9]+([_ -][A-Z0-9]+)*$|^[a-z0-9]+([_-][a-z0-9]+)+$/.test(text)) return text;
    const words = text
        .toLowerCase()
        .split(/[_ -]+/)
        .map((word) => SPELLED[word] ?? word)
        .join(' ');
    return words.charAt(0).toUpperCase() + words.slice(1);
}
