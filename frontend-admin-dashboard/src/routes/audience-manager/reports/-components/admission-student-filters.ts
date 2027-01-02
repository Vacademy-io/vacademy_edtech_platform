import type { AdmissionStudentRow } from '../-services/get-admission-reports';

/** The value a student has when the field is empty, so "none" can be picked like any other. */
export const NONE = '';

export type ListFilterKey =
    | 'source'
    | 'campaign'
    | 'counsellor_id'
    | 'field_value'
    | 'course_tag'
    | 'courses'
    | 'status';

export const LIST_FILTER_KEYS: ListFilterKey[] = [
    'source',
    'campaign',
    'counsellor_id',
    'field_value',
    'course_tag',
    'courses',
    'status',
];

export interface AdmissionStudentFilters {
    /** Name, phone, email or enrolment number. */
    search: string;
    lists: Partial<Record<ListFilterKey, string[]>>;
    /** Number of instalments on the fee plan, inclusive. Blank = no limit. */
    minInstallments: string;
    maxInstallments: string;
}

export const NO_FILTERS: AdmissionStudentFilters = {
    search: '',
    lists: {},
    minInstallments: '',
    maxInstallments: '',
};

/** The values a student has for a list filter: several for a package's courses and statuses. */
export function valuesOf(row: AdmissionStudentRow, key: ListFilterKey): string[] {
    const raw = row[key] ?? NONE;
    if (key !== 'courses' && key !== 'status') return [raw.trim()];
    const parts = raw
        .split(', ')
        .map((v) => v.trim())
        .filter(Boolean);
    return parts.length > 0 ? parts : [NONE];
}

/** The values to offer for a filter, in name order, with "none" last. */
export function optionsFor(rows: AdmissionStudentRow[], key: ListFilterKey): string[] {
    const seen = new Set(rows.flatMap((r) => valuesOf(r, key)));
    return [...seen].sort((a, b) =>
        a === NONE ? 1 : b === NONE ? -1 : a.localeCompare(b, undefined, { sensitivity: 'base' })
    );
}

const digits = (s: string) => s.replace(/\D/g, '');

const asLimit = (s: string): number | null =>
    s.trim() === '' || Number.isNaN(Number(s)) ? null : Number(s);

export function filterStudents(
    rows: AdmissionStudentRow[],
    f: AdmissionStudentFilters
): AdmissionStudentRow[] {
    const text = f.search.trim().toLowerCase();
    const number = digits(f.search);
    const min = asLimit(f.minInstallments);
    const max = asLimit(f.maxInstallments);
    return rows.filter((r) => {
        if (text) {
            const inText = [r.name, r.email, r.enrollment_number, r.phone].some((v) =>
                (v ?? '').toLowerCase().includes(text)
            );
            // A phone typed with spaces, dashes or +91 still finds the stored digits.
            const inPhone = number.length >= 6 && digits(r.phone ?? '').includes(number);
            if (!inText && !inPhone) return false;
        }
        const count = r.installments ?? 0;
        if (min != null && count < min) return false;
        if (max != null && count > max) return false;
        return LIST_FILTER_KEYS.every((key) => {
            const picked = f.lists[key];
            return !picked?.length || valuesOf(r, key).some((v) => picked.includes(v));
        });
    });
}

export const hasFilters = (f: AdmissionStudentFilters): boolean =>
    f.search.trim() !== '' ||
    f.minInstallments !== '' ||
    f.maxInstallments !== '' ||
    LIST_FILTER_KEYS.some((k) => (f.lists[k]?.length ?? 0) > 0);
