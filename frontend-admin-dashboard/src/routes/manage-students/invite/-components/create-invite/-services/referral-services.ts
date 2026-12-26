import { getInstituteId } from '@/constants/helper';
import { GET_REFERRAL_LIST_URL } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import type { IndividualInviteLinkDetails } from '@/types/study-library/individual-invite-interface';
import type { ReferralData } from '../-utils/helper';

export const getReferralProgramDetailsData = async () => {
    const instituteId = getInstituteId();
    const response = await authenticatedAxiosInstance({
        method: 'GET',
        url: GET_REFERRAL_LIST_URL,
        params: {
            source: 'INSTITUTE',
            sourceId: instituteId,
        },
    });
    return response?.data;
};
export const handleGetReferralProgramDetails = () => {
    return {
        queryKey: ['GET_REFERRAL_PROGRAM_DETAILS'],
        queryFn: () => getReferralProgramDetailsData(),
        staleTime: 60 * 60 * 1000,
    };
};

export interface ReferralProgramDetailsIfAllowed {
    /** The referral options of the institute; none when the server refuses the list. */
    options: ReferralData[];
    /** The server answered the list with 403. */
    refused: boolean;
}

// A 403 that says the token is not accepted is about the session, not about the list.
const isRefusal = (error: unknown): boolean => {
    const response = (
        error as { response?: { status?: number; data?: { error?: unknown } } } | null | undefined
    )?.response;
    return response?.status === 403 && response.data?.error !== 'TOKEN_INVALID';
};

/**
 * The referral list for the invite dialog. A refusal (403) is an answer, not a failure: it gives
 * an empty list marked as refused, with no retry, so the dialog opens without referral options.
 * Every other failure is thrown, as in handleGetReferralProgramDetails.
 */
export const handleGetReferralProgramDetailsIfAllowed = () => {
    return {
        // Starts with the key of the plain list, so one invalidation refreshes both.
        queryKey: ['GET_REFERRAL_PROGRAM_DETAILS', 'IF_ALLOWED'],
        queryFn: async (): Promise<ReferralProgramDetailsIfAllowed> => {
            try {
                return { options: await getReferralProgramDetailsData(), refused: false };
            } catch (error) {
                if (isRefusal(error)) return { options: [], refused: true };
                throw error;
            }
        },
        staleTime: 60 * 60 * 1000,
    };
};

/**
 * The referral options an invite itself carries: the one of each payment plan and, for a
 * subscription, the one of each interval. A save made while the list is refused looks the
 * plans' referral choices up here, so the invite keeps the ones it has.
 */
export const referralOptionsOfInvite = (
    invite: IndividualInviteLinkDetails | null | undefined
): ReferralData[] => {
    const byId = new Map<string, ReferralData>();
    const add = (option: unknown) => {
        const id = (option as { id?: unknown } | null | undefined)?.id;
        if (typeof id === 'string' && id !== '' && !byId.has(id)) {
            byId.set(id, option as ReferralData);
        }
    };
    invite?.package_session_to_payment_options?.forEach((entry) => {
        const paymentOption = entry?.payment_option;
        paymentOption?.payment_plans?.forEach((plan) => add(plan?.referral_option));
        try {
            const metadata = JSON.parse(paymentOption?.payment_option_metadata_json || '{}');
            const intervals: unknown = metadata?.subscriptionData?.customIntervals;
            if (Array.isArray(intervals)) {
                intervals.forEach((interval) => add(interval?.referral_option));
            }
        } catch {
            // Metadata that is not JSON holds no referral option.
        }
    });
    return Array.from(byId.values());
};
