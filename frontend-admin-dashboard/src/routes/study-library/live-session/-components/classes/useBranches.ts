import { useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { useInstituteCentres } from '@/routes/financial-management/manage-finances/-hooks/useInstituteCentres';

export interface BranchOption {
    value: string;
    label: string;
}

/**
 * Where classes are held: head office (the institute's own id) and each of its branches. `hasBranches` is false
 * while loading and for an institute without branches, so screens can leave the choice out entirely.
 */
export function useBranches() {
    const { t } = useTranslation('classTimetable');
    const instituteId = getCurrentInstituteId() ?? '';
    const { centres } = useInstituteCentres();
    return useMemo(() => {
        const options: BranchOption[] = [
            { value: instituteId, label: t('branch.headOffice') },
            ...centres
                .filter((c) => c.id !== instituteId)
                .map((c) => ({ value: c.id, label: c.name })),
        ];
        const names = new Map(options.map((o) => [o.value, o.label]));
        return {
            instituteId,
            hasBranches: centres.length > 0,
            options,
            /** A branch's name; empty for an id that is not one of them. */
            nameOf: (id: string | null | undefined) => (id ? names.get(id) ?? '' : ''),
        };
    }, [centres, instituteId, t]);
}
