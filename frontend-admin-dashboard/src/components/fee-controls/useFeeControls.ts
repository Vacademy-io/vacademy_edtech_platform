import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { TokenKey } from '@/constants/auth/tokens';
import { getInstituteId } from '@/constants/helper';
import { isAdminForInstitute } from '@/lib/auth/roleUtils';
import { getTokenDecodedData, getTokenFromCookie } from '@/lib/auth/sessionUtility';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import {
    FEE_CONTROLS_QUERY_KEY,
    FEE_CONTROL_DEFAULTS,
    PENDING_APPROVALS_QUERY_KEY,
    anyFeeControlScreen,
    fetchFeeControlSettings,
    fetchPendingApprovals,
    pendingApprovalCount,
    readFeeControlsFromInstituteSetting,
    type FeeControlValues,
    type PendingApprovals,
} from '@/services/fee-controls';

/** The signed-in user's id, to tell "a request I raised" from one I may decide. */
export function currentUserId(): string {
    const token = getTokenDecodedData(getTokenFromCookie(TokenKey.accessToken));
    const id = (token as { user?: unknown } | undefined)?.user;
    return typeof id === 'string' ? id : '';
}

export interface FeeControlsState {
    instituteId: string;
    /** The switches; every one is off until the setting has been read as on. */
    values: FeeControlValues;
    /** True when at least one switch that adds a screen is on. */
    anyScreen: boolean;
    /** Holds the institute ADMIN role (the server checks again). */
    isAdmin: boolean;
    isLoading: boolean;
}

/**
 * The institute's fee control switches, for showing or hiding what depends on them.
 *
 * While the setting is being read the switches come from the institute details already in
 * memory; if the read fails every switch counts as off, so nothing new is offered that the
 * server might refuse. Shares one cached read across every screen that asks.
 */
export function useFeeControls(): FeeControlsState {
    const instituteId = getInstituteId() ?? '';
    const settingJson = useInstituteDetailsStore((s) => s.instituteDetails?.setting);
    const fromDetails = useMemo(
        () => readFeeControlsFromInstituteSetting(settingJson),
        [settingJson]
    );
    const query = useQuery({
        queryKey: [FEE_CONTROLS_QUERY_KEY, instituteId],
        queryFn: () => fetchFeeControlSettings(instituteId),
        enabled: !!instituteId,
        staleTime: 5 * 60 * 1000,
        retry: 1,
        // A refetch resets the settings form, so it must not happen while an admin is editing.
        refetchOnWindowFocus: false,
        refetchOnReconnect: false,
    });
    const values = query.data ?? (query.isError ? FEE_CONTROL_DEFAULTS : fromDetails);
    return {
        instituteId,
        values,
        anyScreen: anyFeeControlScreen(values),
        isAdmin: isAdminForInstitute(instituteId),
        isLoading: query.isPending && !!instituteId,
    };
}

/** What the waiting-list read settles to: the list, or the answer "you decide nothing". */
type PendingRead = PendingApprovals & { notAnApprover?: boolean };

const httpStatus = (error: unknown): number | undefined =>
    (error as { response?: { status?: number } } | null | undefined)?.response?.status;

/**
 * Requests waiting for the signed-in user's decision. Asked only while approvals or refunds
 * are on. A user who decides nothing gets a refusal from the server; that is an answer, not a
 * failure, so it is kept as one: a failed read would be asked again by every screen that
 * mounts, and the Approvals tab would come and go with each attempt.
 */
export function usePendingApprovals(subOrgIds?: string[]) {
    const { instituteId, values } = useFeeControls();
    const enabled = !!instituteId && (values.discountApproval || values.refunds);
    const query = useQuery({
        queryKey: [PENDING_APPROVALS_QUERY_KEY, instituteId, subOrgIds ?? []],
        queryFn: async (): Promise<PendingRead> => {
            try {
                return await fetchPendingApprovals(instituteId, subOrgIds);
            } catch (error) {
                if (httpStatus(error) !== 403) throw error;
                return {
                    institute_id: instituteId,
                    concessions: [],
                    refunds: [],
                    notAnApprover: true,
                };
            }
        },
        enabled,
        staleTime: 60 * 1000,
        retry: false,
    });
    return {
        query,
        enabled,
        /** The server said this user does not decide requests. */
        notAnApprover: query.data?.notAnApprover === true,
        count: pendingApprovalCount(query.data),
    };
}
