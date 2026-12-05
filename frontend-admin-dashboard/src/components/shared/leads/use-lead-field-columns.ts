import { useCallback, useMemo, useState } from 'react';
import { useCustomFieldSetup } from '@/routes/audience-manager/list/-hooks/useCustomFieldSetup';
import {
    buildLeadFieldColumns,
    hiddenLeadFieldColumns,
    type LeadFieldDef,
} from './lead-field-columns';
import { useListCustomFieldControls } from './use-list-custom-field-controls';

interface UseLeadFieldColumnsArgs {
    /** localStorage key holding this user's show / hide choices for one surface. */
    storageKey: string;
    instituteId?: string;
    /** The questions of the one form being listed. Leave empty for cross-form
     *  lists, which offer the whole institute catalog instead. */
    formFields?: LeadFieldDef[];
    /** Fields seen on the loaded rows, so an answer to a removed or unlisted
     *  field can still be given a column. */
    rowFields?: LeadFieldDef[];
}

const readChoices = (storageKey: string): Record<string, boolean> => {
    try {
        const parsed: unknown = JSON.parse(localStorage.getItem(storageKey) ?? '{}');
        if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
            return Object.fromEntries(
                Object.entries(parsed).filter(([, v]) => typeof v === 'boolean')
            ) as Record<string, boolean>;
        }
    } catch {
        /* corrupt or unavailable storage — fall back to the institute defaults */
    }
    return {};
};

/**
 * The form-field columns of a leads table. Unlike the built-in columns these are
 * stored as explicit choices rather than a "hidden" list: an institute can have
 * many fields, and all of them must stay off until picked or configured as a
 * default (Settings → Display Settings → List Filters → Leads → Column).
 */
export function useLeadFieldColumns({
    storageKey,
    instituteId,
    formFields,
    rowFields,
}: UseLeadFieldColumnsArgs) {
    const { data: setup } = useCustomFieldSetup(instituteId);
    const { columnFieldIds } = useListCustomFieldControls('LEADS', instituteId);

    const fieldColumns = useMemo(() => {
        const catalog: LeadFieldDef[] = [...(setup ?? [])]
            .filter((f) => !f.is_hidden)
            .sort((a, b) => (a.form_order ?? 0) - (b.form_order ?? 0))
            .map((f) => ({ id: f.custom_field_id, name: f.field_name, type: f.field_type }));
        const scoped = formFields?.length
            ? [...formFields, ...catalog.filter((f) => columnFieldIds.includes(f.id))]
            : catalog;
        return buildLeadFieldColumns([...scoped, ...(rowFields ?? [])], columnFieldIds);
    }, [setup, formFields, rowFields, columnFieldIds]);

    const [choices, setChoices] = useState(() => readChoices(storageKey));

    const persist = useCallback(
        (next: Record<string, boolean>) => {
            try {
                localStorage.setItem(storageKey, JSON.stringify(next));
            } catch {
                /* storage blocked/full — keep the in-memory choice */
            }
        },
        [storageKey]
    );

    const hiddenFieldColumns = useMemo(
        () => hiddenLeadFieldColumns(fieldColumns, choices),
        [fieldColumns, choices]
    );

    const toggleFieldColumn = useCallback(
        (columnId: string) => {
            const column = fieldColumns.find((c) => c.id === columnId);
            if (!column) return;
            setChoices((prev) => {
                const next = { ...prev, [columnId]: !(prev[columnId] ?? column.defaultVisible) };
                persist(next);
                return next;
            });
        },
        [fieldColumns, persist]
    );

    const resetFieldColumns = useCallback(() => {
        setChoices({});
        persist({});
    }, [persist]);

    return { fieldColumns, hiddenFieldColumns, toggleFieldColumn, resetFieldColumns };
}
