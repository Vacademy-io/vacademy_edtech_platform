/**
 * Form-field (custom field) columns for the leads tables: which fields can be
 * picked in "Manage Column", and which are ticked before a user has chosen.
 */

/** A form field a leads table could show, from the catalog, a form or a row. */
export interface LeadFieldDef {
    id: string;
    name: string;
    type?: string;
}

export interface LeadFieldColumn {
    /** Table column id. Built from the field NAME, so it survives forms that
     *  carry their own copy of the same question under another field id. */
    id: string;
    label: string;
    /** Every field id behind this label; a row shows the first one it filled. */
    fieldIds: string[];
    fieldType: string;
    /** Ticked for users who have not made their own choice. */
    defaultVisible: boolean;
}

export const LEAD_FIELD_COLUMN_PREFIX = 'cf:';

const normalizeName = (name: string): string => name.trim().toLowerCase().replace(/\s+/g, ' ');

// The person's own name / email / phone already have the Lead name and Contact columns.
const IDENTITY_NAMES = new Set([
    'full_name',
    'full name',
    'name',
    'email',
    'phone',
    'phone number',
    'phone_number',
    'mobile number',
    'mobile_number',
]);

/**
 * One column per distinct field name. Fields the institute shows by default come
 * first, in the order they were configured; the rest keep the order given.
 */
export function buildLeadFieldColumns(
    defs: LeadFieldDef[],
    defaultFieldIds: string[]
): LeadFieldColumn[] {
    const byName = new Map<string, LeadFieldColumn>();
    for (const def of defs) {
        const name = def.name?.trim();
        if (!def.id || !name) continue;
        const key = normalizeName(name);
        if (IDENTITY_NAMES.has(key) || IDENTITY_NAMES.has(def.id)) continue;
        const existing = byName.get(key);
        if (existing) {
            if (!existing.fieldIds.includes(def.id)) existing.fieldIds.push(def.id);
            if (!existing.fieldType && def.type) existing.fieldType = def.type;
        } else {
            byName.set(key, {
                id: `${LEAD_FIELD_COLUMN_PREFIX}${key}`,
                label: name,
                fieldIds: [def.id],
                fieldType: def.type ?? '',
                defaultVisible: false,
            });
        }
    }

    const rank = (column: LeadFieldColumn): number => {
        const positions = column.fieldIds
            .map((id) => defaultFieldIds.indexOf(id))
            .filter((i) => i >= 0);
        return positions.length ? Math.min(...positions) : Number.POSITIVE_INFINITY;
    };

    return [...byName.values()]
        .map((column) => ({ column, rank: rank(column) }))
        .sort((a, b) => (a.rank === b.rank ? 0 : a.rank - b.rank))
        .map(({ column, rank: r }) => ({ ...column, defaultVisible: Number.isFinite(r) }));
}

/** Column ids that are currently off: the user's own choice wins over the default. */
export function hiddenLeadFieldColumns(
    columns: LeadFieldColumn[],
    choices: Record<string, boolean>
): string[] {
    return columns.filter((c) => !(choices[c.id] ?? c.defaultVisible)).map((c) => c.id);
}

/** The value a row has for a column, or null when none of its fields were filled. */
export function leadFieldColumnValue(
    column: LeadFieldColumn,
    values: Record<string, unknown> | null | undefined
): string | null {
    for (const id of column.fieldIds) {
        const value = values?.[id];
        if (value !== null && value !== undefined && value !== '') return String(value);
    }
    return null;
}
