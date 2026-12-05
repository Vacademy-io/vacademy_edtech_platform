import { resolveSystemFieldAccessor } from '@/components/design-system/utils/constants/system-field-columns';
import {
    getSystemFieldDefaultLabel,
    type CustomFieldSettingsData,
} from '@/services/custom-field-settings';

/**
 * One learner-profile column of the Submissions CSV. `key` is a system-field key
 * (CITY, FATHER_NAME, …) or an institute custom field's id; `label` is the exact CSV
 * header — the backend prints it as given, so the tick-list and the file match.
 */
export interface ExportProfileColumn {
    key: string;
    label: string;
}

/**
 * System fields admin_core can fill from the learner's own record, in their default
 * order. Name, Email, Phone Number, Username and Batch are not here: the sheet already
 * has those columns. List-only fields (Status, Attendance, Expiry, billing contact, …)
 * are not learner profile data, so they are not offered either.
 */
export const EXPORTABLE_SYSTEM_FIELD_KEYS = [
    'INSTITUTE_ENROLLMENT_ID',
    'GENDER',
    'DATE_OF_BIRTH',
    'LINKED_INSTITUTE_NAME',
    'FATHER_NAME',
    'MOTHER_NAME',
    'PARENTS_MOBILE_NUMBER',
    'PARENTS_EMAIL',
    'PARENTS_TO_MOTHER_MOBILE_NUMBER',
    'PARENTS_TO_MOTHER_EMAIL',
    'ADDRESS_LINE',
    'CITY',
    'REGION',
    'PIN_CODE',
    'COUNTRY',
] as const;

// Only for fields with no Settings entry and no canonical default label.
const LAST_RESORT_LABELS: Record<string, string> = {
    INSTITUTE_ENROLLMENT_ID: 'Enrollment Number',
    PARENTS_TO_MOTHER_MOBILE_NUMBER: "Mother's Mobile Number",
    PARENTS_TO_MOTHER_EMAIL: "Mother's Email",
};

/**
 * The institute's system fields as Settings → Custom Fields configures them: its own
 * name for each field, its order, and fields it switched off there are not offered —
 * the same rule the live-class attendance table follows. No settings → every field,
 * standard names.
 *
 * Settings keys are matched through the shared resolver, so a legacy key such as
 * "fatherName" still finds FATHER_NAME.
 */
export const buildSystemFieldColumns = (
    settings: CustomFieldSettingsData | null | undefined
): ExportProfileColumn[] => {
    const byAccessor = new Map(
        (settings?.systemFields ?? []).flatMap((field) => {
            const accessor = resolveSystemFieldAccessor(field.key);
            return accessor ? [[accessor, field] as const] : [];
        })
    );

    return EXPORTABLE_SYSTEM_FIELD_KEYS.map((key, index) => {
        const accessor = resolveSystemFieldAccessor(key);
        const setting = accessor ? byAccessor.get(accessor) : undefined;
        const fallback = LAST_RESORT_LABELS[key] ?? key;
        return {
            key,
            setting,
            order: setting?.order ?? EXPORTABLE_SYSTEM_FIELD_KEYS.length * 100 + index,
            label:
                setting?.customValue?.trim() ||
                getSystemFieldDefaultLabel(key, setting?.defaultValue?.trim() || fallback),
        };
    })
        .filter(({ setting }) => setting?.visibility !== false)
        .sort((a, b) => a.order - b.order)
        .map(({ key, label }) => ({ key, label }));
};

/** The institute's live custom fields (School, Roll No, …), in Settings order. */
export const buildLearnerCustomFieldColumns = (
    settings: CustomFieldSettingsData | null | undefined
): ExportProfileColumn[] => {
    const seen = new Set<string>();
    return (settings?.customFields ?? []).flatMap((field) => {
        const label = field.name?.trim();
        if (!field.id || !label || seen.has(field.id)) return [];
        seen.add(field.id);
        return [{ key: field.id, label }];
    });
};

/**
 * Makes every profile label distinct from the sheet's other headers and from each
 * other — a CSV read back with two identical headers loses one column. Same suffix
 * scheme as the backend's safety net, so both agree on the final header.
 */
export const withUniqueLabels = (
    columns: ExportProfileColumn[],
    takenHeaders: string[]
): ExportProfileColumn[] => {
    const used = new Set(takenHeaders.map((header) => header.toLowerCase()));
    return columns.map((column) => {
        let candidate = column.label;
        let suffix = 1;
        while (used.has(candidate.toLowerCase())) {
            candidate = `${column.label} (Profile${suffix === 1 ? '' : ` ${suffix}`})`;
            suffix++;
        }
        used.add(candidate.toLowerCase());
        return { ...column, label: candidate };
    });
};
