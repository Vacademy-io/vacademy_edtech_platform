/**
 * Split names ("Separate first and last name", Settings > Custom Fields).
 *
 * When an institute turns the option on, its default name field (key full_name…) is
 * relabelled "First Name" and a required "Last Name" field (key last_name_inst_<id>) is
 * added. The account name (user.full_name) is always "First Last".
 *
 * Field roles mirror the backend's NameFieldRoles — keep the two sets in step.
 */

export type NameRole = 'FIRST' | 'LAST' | 'NONE';

export interface NameSplitSetting {
    enabled: boolean;
    first_name_field_id?: string | null;
    last_name_field_id?: string | null;
}

const FIRST_KEYS = new Set(['fullname', 'name', 'firstname', 'givenname']);
const LAST_KEYS = new Set(['lastname', 'surname', 'familyname']);

/** `full_name_inst_abc` → `fullname`, "Last Name" → `lastname`. */
export const normalizeNameKey = (keyOrLabel?: string | null): string =>
    (keyOrLabel ?? '')
        .trim()
        .toLowerCase()
        .replace(/_inst_.*$/, '')
        .replace(/[^a-z0-9]/g, '');

const roleOfOne = (keyOrLabel?: string | null): NameRole => {
    const n = normalizeNameKey(keyOrLabel);
    if (FIRST_KEYS.has(n)) return 'FIRST';
    if (LAST_KEYS.has(n)) return 'LAST';
    return 'NONE';
};

/** Role from the field key, falling back to the label when the key says nothing. */
export const roleOfNameField = (key?: string | null, label?: string | null): NameRole => {
    const byKey = roleOfOne(key);
    return byKey !== 'NONE' ? byKey : roleOfOne(label);
};

const clean = (v?: string | null) => (v ?? '').trim().replace(/\s+/g, ' ');

/** "First Last", or whichever half is present. */
export const composeName = (first?: string | null, last?: string | null): string => {
    const f = clean(first);
    const l = clean(last);
    if (!f) return l;
    if (!l) return f;
    return `${f} ${l}`;
};

/**
 * Like composeName but never doubles the last name: when the first answer already holds
 * the whole name ("Jane Smith" + "Smith", older forms) it is returned as it is.
 * Mirrors the backend's NameParts.composeOnce.
 */
export const composeNameOnce = (first?: string | null, last?: string | null): string => {
    const f = clean(first);
    const l = clean(last);
    if (f && l) {
        const lf = f.toLowerCase();
        const ll = l.toLowerCase();
        if (lf === ll || lf.endsWith(` ${ll}`)) return f;
    }
    return composeName(f, l);
};

/** Split at the first space: "Mary Anne Smith" → "Mary" / "Anne Smith". */
export const splitFullName = (fullName?: string | null): { first: string; last: string } => {
    const full = clean(fullName);
    if (!full) return { first: '', last: '' };
    const idx = full.indexOf(' ');
    return idx < 0 ? { first: full, last: '' } : { first: full.slice(0, idx), last: full.slice(idx + 1) };
};

/**
 * Split knowing the stored last name: when the full name ends with it, the rest is the
 * first name ("Mary Anne Smith" + "Smith" → "Mary Anne").
 */
export const withKnownLast = (
    fullName?: string | null,
    knownLast?: string | null
): { first: string; last: string } => {
    const last = clean(knownLast);
    if (!last) return splitFullName(fullName);
    const full = clean(fullName);
    if (full.length > last.length && full.toLowerCase().endsWith(` ${last.toLowerCase()}`)) {
        return { first: full.slice(0, full.length - last.length).trim(), last };
    }
    if (!full || full.toLowerCase() === last.toLowerCase()) return { first: '', last };
    return { first: splitFullName(full).first, last };
};

export interface NameFieldLike {
    id?: string | null;
    key?: string | null;
    fieldKey?: string | null;
    name?: string | null;
    label?: string | null;
    fieldName?: string | null;
}

/** Role of a field, preferring the setting's field ids over its key / label. */
export const roleOfField = (field: NameFieldLike, setting?: NameSplitSetting | null): NameRole => {
    if (setting?.enabled && field.id) {
        if (setting.first_name_field_id && field.id === setting.first_name_field_id) return 'FIRST';
        if (setting.last_name_field_id && field.id === setting.last_name_field_id) return 'LAST';
    }
    return roleOfNameField(
        field.fieldKey ?? field.key ?? null,
        field.fieldName ?? field.label ?? field.name ?? null
    );
};

/** The first-name and last-name fields among `fields` (first match of each wins). */
export const findNameFields = <T extends NameFieldLike>(
    fields: T[],
    setting?: NameSplitSetting | null
): { first?: T; last?: T } => {
    let first: T | undefined;
    let last: T | undefined;
    (fields ?? []).forEach((f) => {
        const role = roleOfField(f, setting);
        if (role === 'FIRST' && !first) first = f;
        else if (role === 'LAST' && !last) last = f;
    });
    return { first, last };
};

/** True when the option is on and both name fields are known. */
export const isNameSplitOn = (setting?: NameSplitSetting | null): boolean => setting?.enabled === true;
