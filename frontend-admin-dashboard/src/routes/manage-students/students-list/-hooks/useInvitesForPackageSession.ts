import { useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { GET_INVITE_LINKS } from '@/constants/urls';
import { EnrollInviteProjection } from '../-types/bulk-assign-types';

interface InviteListResponse {
    content: EnrollInviteProjection[];
}

/**
 * A batch can carry far more invites than one list page (one or two per sales partner), and
 * its DEFAULT invite is usually the oldest, so it sorts last. Ask for all of them: with only
 * the newest page, the default is neither found nor offered.
 */
const ALL_INVITES_PAGE_SIZE = 1000;

export const fetchInvitesForPackageSession = async (
    instituteId: string,
    packageSessionId: string
): Promise<EnrollInviteProjection[]> => {
    const params = new URLSearchParams({
        instituteId,
        pageNo: '0',
        pageSize: String(ALL_INVITES_PAGE_SIZE),
    });
    const response = await authenticatedAxiosInstance.post<InviteListResponse>(
        `${GET_INVITE_LINKS}?${params}`,
        {
            package_session_ids: [packageSessionId],
            sort_columns: { created_at: 'desc' },
        }
    );
    return response.data?.content ?? [];
};

/**
 * Bare SUB_ORG admin/scoped invites are never offered: enrolling a learner through those
 * makes them a ROOT_ADMIN. SUBORG_LEARNER stays selectable.
 */
export const isSelectableInvite = (invite: EnrollInviteProjection) =>
    !!invite.id && (invite.tag ?? '').trim().toUpperCase() !== 'SUB_ORG';

/**
 * The invite Auto mode enrolls through: the active DEFAULT-tagged one, or the only active
 * one when there is no DEFAULT. Undefined when there is nothing to pick or several to
 * choose from.
 */
export const findAutoInvite = (invites: EnrollInviteProjection[]) => {
    const active = invites.filter((i) => i.status === 'ACTIVE' && isSelectableInvite(i));
    const defaultInvite = active.find((i) => i.tag === 'DEFAULT');
    return {
        invite: defaultInvite ?? (active.length === 1 ? active[0] : undefined),
        isDefault: !!defaultInvite,
        activeCount: active.length,
    };
};

export const useInvitesForPackageSession = ({
    instituteId,
    packageSessionId,
    enabled = true,
}: {
    instituteId: string;
    packageSessionId: string;
    enabled?: boolean;
}) => {
    return useQuery({
        queryKey: ['invites-for-ps', 'all', instituteId, packageSessionId],
        queryFn: () => fetchInvitesForPackageSession(instituteId, packageSessionId),
        enabled: enabled && !!instituteId && !!packageSessionId,
        staleTime: 5 * 60 * 1000,
    });
};
