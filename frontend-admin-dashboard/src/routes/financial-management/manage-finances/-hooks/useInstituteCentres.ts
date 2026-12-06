import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { getInstituteId } from '@/constants/helper';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { OtherTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import {
    listAccessibleSubOrgs,
    type AccessibleSubOrg,
} from '@/routes/manage-custom-teams/-services/custom-team-services';

/** Filter value the fee search understands as "learners with no centre". */
export const NO_CENTRE_FILTER_VALUE = 'NONE';

export interface InstituteCentre {
    id: string;
    name: string;
}

/** Keeps only usable rows; anything that is not a list of {id, name} gives none. */
export function toCentres(raw: unknown): InstituteCentre[] {
    if (!Array.isArray(raw)) return [];
    const seen = new Set<string>();
    const centres: InstituteCentre[] = [];
    for (const item of raw as Array<Partial<AccessibleSubOrg> | null | undefined>) {
        const id = typeof item?.id === 'string' ? item.id.trim() : '';
        if (!id || seen.has(id)) continue;
        seen.add(id);
        const name = typeof item?.name === 'string' ? item.name.trim() : '';
        centres.push({ id, name: name || id });
    }
    return centres.sort((a, b) => a.name.localeCompare(b.name));
}

/**
 * The centres (sub-orgs) the signed-in user can see in this institute, for the
 * fee list's centre column and filter. `hasCentres` stays false while loading,
 * on error and for an institute with none, so those cases render the list
 * exactly as it was before centres existed.
 */
export function useInstituteCentres() {
    const instituteId = getInstituteId();
    const { data } = useQuery({
        // Same key and fetcher as the learner list's filter, so the two share a cache.
        queryKey: ['ACCESSIBLE_SUB_ORGS', instituteId],
        queryFn: () => listAccessibleSubOrgs(instituteId as string),
        enabled: !!instituteId,
        staleTime: 5 * 60 * 1000,
        retry: 1,
    });
    const centres = useMemo(() => toCentres(data), [data]);
    return {
        centres,
        hasCentres: centres.length > 0,
        /** The institute's own word for a centre (Settings → Naming). */
        centreTerm: getTerminology(OtherTerms.SubOrg, SystemTerms.SubOrg),
    };
}
