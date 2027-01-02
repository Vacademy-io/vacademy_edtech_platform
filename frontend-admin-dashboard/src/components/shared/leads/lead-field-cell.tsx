import type { TFunction } from 'i18next';
import { formatCustomFieldValue } from '@/routes/audience-manager/list/-utils/format-custom-field-value';
import { leadFieldColumnValue, type LeadFieldColumn } from './lead-field-columns';

/** One answer in a leads table's form-field column. */
export function LeadFieldCell({
    column,
    values,
    t,
}: {
    column: LeadFieldColumn;
    values: Record<string, unknown> | undefined;
    t: TFunction;
}) {
    const display = formatCustomFieldValue(
        leadFieldColumnValue(column, values),
        column.fieldType,
        t
    );
    if (display === '-') return <span className="text-neutral-300">—</span>;
    // Uploaded files are stored as links.
    if (/^https?:\/\//i.test(display)) {
        return (
            <a
                href={display}
                target="_blank"
                rel="noreferrer"
                onClick={(e) => e.stopPropagation()}
                className="block max-w-56 truncate text-sm text-primary-600 hover:underline"
                title={display}
            >
                {display}
            </a>
        );
    }
    return (
        <span className="block max-w-56 truncate text-sm text-neutral-700" title={display}>
            {display}
        </span>
    );
}
