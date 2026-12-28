/**
 * Screen-level masking of lead contact details (names, phone numbers, emails).
 *
 * Responses are rewritten before any screen sees them, and the originals are kept in memory
 * so a request that sends a masked value back (open a WhatsApp conversation, save a status)
 * goes out with the real one. This only changes what is displayed: the server still sends the
 * real values, so it is not a security boundary.
 */

/** A phone number split into its country calling code and the digits after it. */
export interface PhoneCountry {
    code: string;
    national: string;
}

/** Finds the country of a number, or null when it is not certain. */
export type PhoneCountrySplitter = (value: string) => PhoneCountry | null;

export interface MaskOptions {
    names: boolean;
    phones: boolean;
    emails: boolean;
    /** When given, masked phone numbers keep their country code (`+971•••••••67`). */
    phoneCountry?: PhoneCountrySplitter;
}

export const MASK_CHAR = '•';

type Kind = 'name' | 'phone' | 'email';

/** masked text -> the original it stands for. Every masked text maps to exactly one original. */
export type MaskRegistry = Map<string, string>;

export const createMaskRegistry = (): MaskRegistry => new Map();

/** Keys compare without case, `_` or `-`, so `lead_name` and `leadName` are one key. */
const normalizeKey = (key: string): string => key.replace(/[_-]/g, '').toLowerCase();

/** Keys that hold the name of a lead or contact, wherever lead data is shown. */
const NAME_KEYS = new Set([
    'leadname',
    'leadfullname',
    'fullname',
    'parentname',
    'parentfullname',
    'studentname',
    'childname',
    'contactname',
    'fathersname',
    'mothersname',
    'customername',
    'sendername',
    'counterpartyname',
    'enquiredby',
]);

const PHONE_KEY = /(phone|mobile|whatsapp(number|no)$|contact(number|no)$)/;
const PHONE_KEY_EXTRA = new Set(['leadnumber', 'fromnumber', 'tonumber', 'counterpartynumber']);

/** Custom-field labels whose value identifies a person. */
const NAME_FIELD_LABEL = /^(?!.*(campaign|course|school|institute|batch|user\s*name)).*name/i;
const PHONE_FIELD_LABEL = /(phone|mobile|whats\s*app|contact\s*(number|no))/i;

const EMAIL_WHOLE = /^[^\s@<>()]+@[^\s@<>()]+\.[^\s@<>().]+$/;
const EMAIL_INSIDE = /[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g;
/** A value that is nothing but a phone number: `+<country>…` or an Indian mobile. */
const PHONE_WHOLE = /^(\+\d[\d\s()-]{7,17}\d|(91[\s-]?)?[6-9]\d{4}[\s-]?\d{5})$/;
/**
 * The same, inside a sentence ("Called +91 90000 00010"). The first group is the character
 * before the number: a lookbehind would break parsing on older iOS WebViews.
 */
const PHONE_INSIDE =
    /(^|[^\w/=.+-])(\+\d{1,3}[\s-]?\d{4,5}[\s-]?\d{5,6}|(?:91[\s-]?)?[6-9]\d{9})(?![\w/=-])/g;

const isPhoneKey = (key: string): boolean => PHONE_KEY_EXTRA.has(key) || PHONE_KEY.test(key);
const isIdLikeKey = (key: string): boolean => /(id|ids|at|time|date|timestamp)$/.test(key);

const looksLikePhone = (value: string): boolean =>
    /^[+\d\s().-]+$/.test(value) && value.replace(/\D/g, '').length >= 7;

const maskNameText = (value: string): string =>
    value
        .trim()
        .split(/\s+/)
        .map((word) => `${Array.from(word)[0] ?? ''}${MASK_CHAR.repeat(4)}`)
        .join(' ');

/** Keeps `+91` (if written with the plus) and the last two digits. */
const maskPhoneText = (value: string): string => {
    const trimmed = value.trim();
    const prefix = /^\+91/.test(trimmed) ? '+91' : '';
    const digits = trimmed.slice(prefix.length).replace(/\D/g, '');
    return `${prefix}${MASK_CHAR.repeat(Math.max(digits.length - 2, 4))}${digits.slice(-2)}`;
};

/** Keeps the country code and the last two digits: `+971•••••••67`. */
const maskPhoneWithCountry = (value: string, splitCountry: PhoneCountrySplitter): string => {
    const split = splitCountry(value);
    if (!split) return maskPhoneText(value);
    const { code, national } = split;
    return `+${code}${MASK_CHAR.repeat(Math.max(national.length - 2, 4))}${national.slice(-2)}`;
};

const maskEmailText = (value: string): string => {
    const [local = '', domain = ''] = value.trim().split('@');
    const dot = domain.lastIndexOf('.');
    const suffix = dot > 0 ? domain.slice(dot) : '';
    return `${local.charAt(0)}${MASK_CHAR.repeat(4)}@${domain.charAt(0)}${MASK_CHAR.repeat(4)}${suffix}`;
};

const MASKERS: Record<Kind, (value: string, options: MaskOptions) => string> = {
    name: maskNameText,
    phone: (value, options) =>
        options.phoneCountry
            ? maskPhoneWithCountry(value, options.phoneCountry)
            : maskPhoneText(value),
    email: maskEmailText,
};

/** Masks one value and remembers it. Two originals never share a masked text. */
const mask = (value: string, kind: Kind, registry: MaskRegistry, options: MaskOptions): string => {
    if (!value.trim() || value.includes(MASK_CHAR)) return value;
    let masked = MASKERS[kind](value, options);
    // The same number stored two ways (`9715…` and `+971 5…`) masks alike once the code shows;
    // the extra dot then goes before the last digits so the number still ends in digits.
    const beforeDigits = kind === 'phone' && !!options.phoneCountry;
    const widen = (text: string): string => {
        const next = beforeDigits ? text.replace(/(\d+)$/, `${MASK_CHAR}$1`) : text;
        return next === text ? text + MASK_CHAR : next;
    };
    while (registry.has(masked) && registry.get(masked) !== value) masked = widen(masked);
    registry.set(masked, value);
    return masked;
};

const maskInsideText = (value: string, options: MaskOptions, registry: MaskRegistry): string => {
    if (/^(https?:|data:|blob:)/i.test(value)) return value;
    let out = value;
    if (options.emails && out.includes('@')) {
        out = out.replace(EMAIL_INSIDE, (found) => mask(found, 'email', registry, options));
    }
    if (options.phones && /\s/.test(out)) {
        out = out.replace(
            PHONE_INSIDE,
            (_found, before: string, phone: string) =>
                before + mask(phone, 'phone', registry, options)
        );
    }
    return out;
};

const maskString = (
    value: string,
    key: string,
    options: MaskOptions,
    registry: MaskRegistry
): string => {
    if (EMAIL_WHOLE.test(value.trim())) {
        return options.emails ? mask(value, 'email', registry, options) : value;
    }
    if (isPhoneKey(key) && looksLikePhone(value)) {
        return options.phones ? mask(value, 'phone', registry, options) : value;
    }
    if (!isIdLikeKey(key) && PHONE_WHOLE.test(value.trim())) {
        return options.phones ? mask(value, 'phone', registry, options) : value;
    }
    if (NAME_KEYS.has(key)) {
        return options.names ? mask(value, 'name', registry, options) : value;
    }
    return maskInsideText(value, options, registry);
};

type Plain = Record<string, unknown>;

const isPlainObject = (value: unknown): value is Plain =>
    !!value && typeof value === 'object' && Object.getPrototypeOf(value) === Object.prototype;

/** A team member (not a lead): they carry role names other than STUDENT / PARENT. */
const isStaffRecord = (record: Plain): boolean => {
    const roles = record.roles;
    if (!Array.isArray(roles)) return false;
    return roles.some((role) => {
        const name = typeof role === 'string' ? role : (role as Plain | null)?.role_name;
        return typeof name === 'string' && !/^(student|parent|learner)$/i.test(name);
    });
};

const labelKind = (label: unknown): Kind | null => {
    if (typeof label !== 'string') return null;
    if (PHONE_FIELD_LABEL.test(label)) return 'phone';
    if (NAME_FIELD_LABEL.test(label)) return 'name';
    return null;
};

const enabled = (kind: Kind, options: MaskOptions): boolean =>
    kind === 'name' ? options.names : kind === 'phone' ? options.phones : options.emails;

const maskLabelled = (
    value: unknown,
    kind: Kind | null,
    options: MaskOptions,
    registry: MaskRegistry
): unknown => {
    if (!kind || typeof value !== 'string' || EMAIL_WHOLE.test(value.trim())) return undefined;
    if (!enabled(kind, options)) return value;
    if (kind === 'phone' && !looksLikePhone(value)) return undefined;
    return mask(value, kind, registry, options);
};

export interface MaskContext {
    options: MaskOptions;
    registry: MaskRegistry;
    /** The signed-in user: their own record is never masked. */
    selfUserId?: string;
    /** Email-inbox and chat rows call the person simply `name`. */
    plainNameIsPerson?: boolean;
}

/** Returns a masked copy of a response body. Non-JSON values (Blob, Date…) pass through. */
export function maskContactData<T>(data: T, context: MaskContext): T {
    const { options, registry, selfUserId, plainNameIsPerson } = context;

    const walk = (value: unknown, key: string): unknown => {
        if (typeof value === 'string') return maskString(value, key, options, registry);
        if (typeof value === 'number' && isPhoneKey(key) && String(value).length >= 7) {
            return options.phones ? mask(String(value), 'phone', registry, options) : value;
        }
        if (Array.isArray(value)) return value.map((item) => walk(item, key));
        if (!isPlainObject(value)) return value;

        if (selfUserId && value.id === selfUserId) return value;
        if (isStaffRecord(value)) return value;

        const metadata = (value.custom_field_metadata ?? value.customFieldMetadata) as
            | Plain
            | undefined;
        const rowKind = labelKind(value.field_name ?? value.fieldName);
        const isPersonRow =
            plainNameIsPerson &&
            (typeof value.email === 'string' || typeof value.phone === 'string');

        const out: Plain = {};
        for (const [rawKey, child] of Object.entries(value)) {
            const childKey = normalizeKey(rawKey);
            if (
                (childKey === 'customfieldvalues' || childKey === 'customfields') &&
                metadata &&
                isPlainObject(child)
            ) {
                const fields: Plain = {};
                for (const [fieldKey, fieldValue] of Object.entries(child)) {
                    const meta = metadata[fieldKey] as Plain | undefined;
                    const kind = labelKind(meta?.fieldName ?? meta?.field_name ?? fieldKey);
                    fields[fieldKey] =
                        maskLabelled(fieldValue, kind, options, registry) ??
                        walk(fieldValue, normalizeKey(fieldKey));
                }
                out[rawKey] = fields;
                continue;
            }
            // Field definitions describe a form; their text is not a person's.
            if (childKey === 'customfieldmetadata') {
                out[rawKey] = child;
                continue;
            }
            if (rowKind && (childKey === 'value' || childKey === 'fieldvalue')) {
                const labelled = maskLabelled(child, rowKind, options, registry);
                if (labelled !== undefined) {
                    out[rawKey] = labelled;
                    continue;
                }
            }
            if (isPersonRow && childKey === 'name' && typeof child === 'string') {
                out[rawKey] =
                    options.names && !EMAIL_WHOLE.test(child)
                        ? mask(child, 'name', registry, options)
                        : walk(child, childKey);
                continue;
            }
            out[rawKey] = walk(child, childKey);
        }
        return out;
    };

    return walk(data, '') as T;
}

/** Puts the originals back into a string that carries masked values (raw or URL-encoded). */
export function restoreText(value: string, registry: MaskRegistry): string {
    if (!value.includes(MASK_CHAR) && !value.includes('%E2%80%A2')) return value;
    const exact = registry.get(value);
    if (exact !== undefined) return exact;
    let out = value;
    // Longest first, so a masked value that contains another is replaced as a whole.
    const entries = [...registry.entries()].sort((a, b) => b[0].length - a[0].length);
    for (const [masked, original] of entries) {
        out = out.split(masked).join(original);
        out = out.split(encodeURIComponent(masked)).join(encodeURIComponent(original));
    }
    return out;
}

export function restoreContactData<T>(data: T, registry: MaskRegistry): T {
    if (typeof data === 'string') return restoreText(data, registry) as T;
    if (typeof URLSearchParams !== 'undefined' && data instanceof URLSearchParams) {
        const params = new URLSearchParams();
        data.forEach((value, key) => params.append(key, restoreText(value, registry)));
        return params as T;
    }
    if (Array.isArray(data)) return data.map((item) => restoreContactData(item, registry)) as T;
    if (!isPlainObject(data)) return data;
    return Object.fromEntries(
        Object.entries(data).map(([key, value]) => [key, restoreContactData(value, registry)])
    ) as T;
}

/** A run of dots this long only comes from a mask: names, numbers and emails all carry one. */
const LEFTOVER_MASK = new RegExp(`${MASK_CHAR}{4,}`);

/**
 * True when something about to be saved or sent still carries a mask that could not be turned
 * back (a first name cut out of a masked name, an edited field), or a phone a form cut down to
 * the couple of digits a mask leaves. Either would overwrite a real detail or reach a lead.
 */
export function carriesBrokenContact(data: unknown, options: MaskOptions): boolean {
    const walk = (value: unknown, key: string): boolean => {
        if (typeof value === 'string') {
            if (LEFTOVER_MASK.test(value)) return true;
            const isPhoneField = isPhoneKey(key) && !/(code|id|count|length|digits)$/.test(key);
            if (!options.phones || !isPhoneField) return false;
            const digits = value.replace(/\D/g, '').length;
            return looksNumeric(value) && digits > 0 && digits < 7;
        }
        if (Array.isArray(value)) return value.some((item) => walk(item, key));
        if (!isPlainObject(value)) return false;
        return Object.entries(value).some(([k, v]) => walk(v, normalizeKey(k)));
    };
    // The shared client sends JSON bodies as objects, but some callers stringify first.
    if (typeof data === 'string' && /^\s*[[{]/.test(data)) {
        try {
            return walk(JSON.parse(data), '');
        } catch {
            return walk(data, '');
        }
    }
    return walk(data, '');
}

const looksNumeric = (value: string): boolean => /^[+\d\s().-]+$/.test(value);
