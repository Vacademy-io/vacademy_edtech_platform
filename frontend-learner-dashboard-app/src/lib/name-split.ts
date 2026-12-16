/**
 * "Separate first and last name" (institute setting NAME_SPLIT_SETTING).
 *
 * With it on, the institute's default name field (key full_name...) is labelled
 * "First Name" and a required "Last Name" field sits next to it. The account
 * name (user.full_name) is always "First Last".
 *
 * Role rules mirror the backend NameFieldRoles: keep them in step.
 */

export interface NameSplitSetting {
    enabled: boolean;
    first_name_field_id?: string | null;
    last_name_field_id?: string | null;
}

export const NAME_SPLIT_OFF: NameSplitSetting = { enabled: false };

export type NameRole = "FIRST" | "LAST" | "NONE";

const FIRST_KEYS = new Set(["fullname", "name", "firstname", "givenname"]);
const LAST_KEYS = new Set(["lastname", "surname", "familyname"]);

/** `full_name_inst_abc` → `fullname`, "Last Name" → `lastname`. */
export const normalizeNameKey = (keyOrLabel?: string | null): string =>
    (keyOrLabel ?? "")
        .trim()
        .toLowerCase()
        .replace(/_inst_.*$/, "")
        .replace(/[^a-z0-9]/g, "");

const roleOfOne = (keyOrLabel?: string | null): NameRole => {
    const n = normalizeNameKey(keyOrLabel);
    if (FIRST_KEYS.has(n)) return "FIRST";
    if (LAST_KEYS.has(n)) return "LAST";
    return "NONE";
};

/**
 * How strongly a FIRST-role field points at the first name, for forms that still
 * carry an older name field next to First Name: 3 for the configured First Name
 * field, 2 for a first / full / given name key or label, 1 for a bare "name".
 * Mirrors the backend NameFieldRoles.firstRank.
 */
export const firstNameRankOf = (
    field: { id?: string | null; key?: string | null; label?: string | null },
    setting?: NameSplitSetting | null
): number => {
    if (field.id && setting?.first_name_field_id && field.id === setting.first_name_field_id) return 3;
    const rankOne = (v?: string | null) => {
        const n = normalizeNameKey(v);
        if (!FIRST_KEYS.has(n)) return 0;
        return n === "name" ? 1 : 2;
    };
    return Math.max(1, rankOne(field.key) || rankOne(field.label));
};

/**
 * Name role of a field: by its id when the setting names it, then by key,
 * then by label.
 */
export const nameRoleOf = (
    field: { id?: string | null; key?: string | null; label?: string | null },
    setting?: NameSplitSetting | null
): NameRole => {
    if (field.id && setting) {
        if (setting.first_name_field_id && field.id === setting.first_name_field_id) return "FIRST";
        if (setting.last_name_field_id && field.id === setting.last_name_field_id) return "LAST";
    }
    const byKey = roleOfOne(field.key);
    return byKey !== "NONE" ? byKey : roleOfOne(field.label);
};

/** "First Last", or whichever half is present. */
export const composeFullName = (first?: string | null, last?: string | null): string => {
    const f = (first ?? "").trim().replace(/\s+/g, " ");
    const l = (last ?? "").trim().replace(/\s+/g, " ");
    if (!f) return l;
    if (!l) return f;
    return `${f} ${l}`;
};

/**
 * Splits an existing full name for prefill. When the stored last name is known
 * and the full name ends with it, the rest is the first name; a one-word full
 * name takes it as the last name; otherwise split at the first space.
 */
export const splitFullName = (
    fullName?: string | null,
    knownLast?: string | null
): { first: string; last: string } => {
    const full = (fullName ?? "").trim().replace(/\s+/g, " ");
    const last = (knownLast ?? "").trim().replace(/\s+/g, " ");
    if (last) {
        if (full.length > last.length && full.toLowerCase().endsWith(` ${last.toLowerCase()}`)) {
            return { first: full.slice(0, full.length - last.length).trim(), last };
        }
        if (!full || full.toLowerCase() === last.toLowerCase()) return { first: "", last };
        // One-word account name: the stored last name fills the gap. Otherwise the account
        // name wins over a stored last name it does not end with (mirrors the backend).
        if (!full.includes(" ")) return { first: full, last };
    }
    if (!full) return { first: "", last: "" };
    const idx = full.indexOf(" ");
    return idx < 0 ? { first: full, last: "" } : { first: full.slice(0, idx), last: full.slice(idx + 1) };
};

export interface NamedEntry {
    id?: string | null;
    key?: string | null;
    label?: string | null;
    value?: unknown;
}

const asText = (v: unknown): string => (typeof v === "string" ? v : v == null ? "" : String(v));

/*
 * The setting last read for each institute (by useNameSplit / fetchNameSplitSetting),
 * so name helpers called outside React - form submit services - can tell whether
 * split names are on without a fetch of their own.
 */
const knownSettings = new Map<string, NameSplitSetting>();

export const rememberNameSplit = (instituteId: string | null | undefined, setting: NameSplitSetting) => {
    if (instituteId) knownSettings.set(instituteId, setting);
};

/**
 * The remembered setting for this institute; with no id, any remembered enabled
 * setting (a public form only ever loads one institute); otherwise off.
 */
export const getKnownNameSplit = (instituteId?: string | null): NameSplitSetting => {
    if (instituteId) return knownSettings.get(instituteId) ?? NAME_SPLIT_OFF;
    for (const setting of knownSettings.values()) {
        if (setting.enabled) return setting;
    }
    return NAME_SPLIT_OFF;
};

/**
 * "First Last" when split names are on and the entries hold a non-blank
 * LAST-role answer; otherwise null so the caller keeps its existing name logic.
 * When the first-name answer already ends with (or equals) the last name - a
 * form whose name field still holds the whole name next to a Last Name field -
 * it is returned unchanged, so the last name is never doubled.
 */
/**
 * True when the form carries the institute's own Last Name field (key
 * last_name_inst_...). The switch puts it on every form and takes it off every
 * form again, so its presence means separate names are on - even before the
 * setting has loaded, or when loading it failed.
 */
export const hasSystemLastNameField = (entries: NamedEntry[]): boolean =>
    entries.some((e) => (e.key ?? "").trim().toLowerCase().startsWith("last_name_inst_"));

/** The setting to use for a form: the loaded one, or "on" when the form itself shows it. */
export const nameSplitForForm = (
    entries: NamedEntry[],
    setting?: NameSplitSetting | null,
    instituteId?: string | null
): NameSplitSetting => {
    const effective = setting ?? getKnownNameSplit(instituteId);
    if (effective.enabled) return effective;
    return hasSystemLastNameField(entries) ? { enabled: true } : effective;
};

export const composeFromEntries = (
    entries: NamedEntry[],
    setting?: NameSplitSetting | null,
    instituteId?: string | null
): string | null => {
    const effective = nameSplitForForm(entries, setting, instituteId);
    if (!effective.enabled) return null;
    // The configured First Name field wins over an older name field on the same form,
    // whatever order the entries come in.
    let first = "";
    let firstRank = 0;
    let last = "";
    let lastConfigured = false;
    for (const e of entries) {
        const role = nameRoleOf(e, effective);
        const v = asText(e.value).trim();
        if (!v) continue;
        if (role === "LAST") {
            const configured = !!e.id && e.id === effective.last_name_field_id;
            if (!last || (configured && !lastConfigured)) {
                last = v;
                lastConfigured = configured;
            }
        } else if (role === "FIRST") {
            const rank = firstNameRankOf(e, effective);
            if (rank > firstRank) {
                first = v;
                firstRank = rank;
            }
        }
    }
    if (!last) return null;
    const f = first.replace(/\s+/g, " ");
    const l = last.replace(/\s+/g, " ").toLowerCase();
    if (f && (f.toLowerCase() === l || f.toLowerCase().endsWith(` ${l}`))) return f;
    return composeFullName(first, last);
};

/** Parses NAME_SPLIT_SETTING out of an institute settings object or JSON string. */
export const readNameSplitFromSettings = (raw: unknown): NameSplitSetting => {
    let parsed: unknown = raw;
    if (typeof raw === "string") {
        try {
            parsed = JSON.parse(raw);
        } catch {
            return NAME_SPLIT_OFF;
        }
    }
    const data = (parsed as { setting?: Record<string, { data?: Partial<NameSplitSetting> }> } | null)
        ?.setting?.NAME_SPLIT_SETTING?.data;
    if (!data || data.enabled !== true) return NAME_SPLIT_OFF;
    return {
        enabled: true,
        first_name_field_id: data.first_name_field_id ?? null,
        last_name_field_id: data.last_name_field_id ?? null,
    };
};
