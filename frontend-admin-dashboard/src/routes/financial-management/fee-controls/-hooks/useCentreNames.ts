import { useCallback, useMemo } from 'react';
import { useInstituteCentres } from '@/routes/financial-management/manage-finances/-hooks/useInstituteCentres';

/**
 * The centres the signed-in user can see, and a way to name the centre on a record. A record
 * with no centre belongs to the institute itself; a centre this user cannot see is named by
 * the fallback rather than by its id.
 */
export function useCentreNames() {
    const { centres, hasCentres, centreTerm } = useInstituteCentres();
    const names = useMemo(() => {
        const map = new Map<string, string>();
        centres.forEach((centre) => map.set(centre.id, centre.name));
        return map;
    }, [centres]);
    const centreName = useCallback(
        (subOrgId: string | null | undefined, institute: string, other: string): string =>
            subOrgId ? names.get(subOrgId) ?? other : institute,
        [names]
    );
    return { centres, hasCentres, centreTerm, centreName };
}
