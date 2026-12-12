/**
 * Institutes store custom-field types in mixed case (DROPDOWN, dropdown, NUMBER, ...).
 * The audience filter UI only knows three shapes, so collapse every stored type into
 * one of them once, where the field list is loaded. A choice field without options
 * falls back to free text so the admin can still filter on it.
 */
const CHOICE_TYPES = new Set([
    'dropdown',
    'select',
    'radio',
    'multi_select',
    'multiselect',
    'checkbox',
]);

export function filterFieldType(type: string | undefined, options?: string[]): string {
    const t = (type ?? '').trim().toLowerCase();
    if (CHOICE_TYPES.has(t) && (options?.length ?? 0) > 0) return 'dropdown';
    if (t === 'number') return 'number';
    return 'text';
}
