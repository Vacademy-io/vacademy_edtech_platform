import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { FilterSelect } from '@/components/design-system/filter-select';
import { fetchCounsellors } from '@/routes/counsellors/-services/counsellor-workbench-services';

/**
 * Counsellor filter for the CRM pages with numbers (Reports Center, Call Log). Options are every
 * COUNSELLOR-role user the caller may see: their own tree for scoped callers, the whole institute
 * for admins.
 *
 * Hidden when the caller has no roster to pick from: the roster call is refused or it is empty.
 * The backend's own scoping already pins the numbers to the caller then.
 */
export function CounsellorScopePicker({
    instituteId,
    value,
    selectedName,
    onChange,
}: {
    instituteId: string;
    value: string | undefined;
    /** Shown for `value` when it is not in the roster (picked from a report row). */
    selectedName?: string;
    onChange: (userId: string | undefined) => void;
}) {
    const { t } = useTranslation('crmPages');
    const rosterQuery = useQuery({
        queryKey: ['report-counsellor-roster', instituteId],
        enabled: !!instituteId,
        retry: false,
        staleTime: 5 * 60 * 1000,
        queryFn: () => fetchCounsellors(instituteId, { size: 500 }),
    });

    const options = useMemo(() => {
        const list = (rosterQuery.data?.content ?? [])
            .map((c) => ({ value: c.user_id, label: c.full_name ?? c.email ?? c.user_id }))
            .sort((a, b) => a.label.localeCompare(b.label));
        // Someone picked from a report row may be outside the roster (e.g. an admin who
        // enrolled students): keep them selectable so the picker never shows blank.
        if (value && !list.some((o) => o.value === value)) {
            list.unshift({ value, label: selectedName ?? value });
        }
        return list;
    }, [rosterQuery.data, value, selectedName]);

    if (!value && (rosterQuery.isError || options.length === 0)) return null;

    return (
        <FilterSelect
            label={t('counsellorPicker.all')}
            ariaLabel={t('counsellorPicker.ariaLabel')}
            value={value ?? ''}
            onChange={(next) => onChange(next || undefined)}
            options={options}
        />
    );
}
