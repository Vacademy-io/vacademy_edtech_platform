/** Optional parts of an enrolled student's fee plan (transport, hostel): which they take, starting and stopping one. */
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';

export interface OptionalFee {
    id: string;
    name: string;
    /** The whole part, as the plan prices it. */
    total: number;
    taken: boolean;
    /** Still unpaid on the part's bills. */
    owed: number;
    /** The plan's schedule for the part. Empty = one amount. */
    installments: Array<{ due_date: string | null; amount: number }>;
}

const base = (userPlanId: string) =>
    `${BASE_URL}/admin-core-service/v1/fee-management/user-plan/${userPlanId}/optional-fees`;

export const optionalFeesKey = (userPlanId: string) => [
    'cpo-side-view',
    'optional-fees',
    userPlanId,
];

export const useOptionalFees = (userPlanId: string | null) =>
    useQuery({
        queryKey: optionalFeesKey(userPlanId ?? ''),
        queryFn: async (): Promise<OptionalFee[]> =>
            (await authenticatedAxiosInstance.get(base(userPlanId as string))).data,
        enabled: !!userPlanId,
        refetchOnWindowFocus: false,
    });

/**
 * What starting the part on a date bills: the instalments falling due on or after it, or the whole
 * amount when the part has no schedule. Dates are compared as YYYY-MM-DD text, so no time zone moves them.
 */
export function billedFrom(fee: OptionalFee, fromDate: string): { count: number; amount: number } {
    if (fee.installments.length === 0) return { count: 1, amount: fee.total };
    const due = fee.installments.filter((i) => !i.due_date || i.due_date >= fromDate);
    return { count: due.length, amount: due.reduce((sum, i) => sum + (i.amount ?? 0), 0) };
}

export const useChangeOptionalFee = (userPlanId: string, userId?: string | null) => {
    const queryClient = useQueryClient();
    return useMutation({
        mutationFn: async (input: {
            feeId: string;
            action: 'add' | 'stop';
            fromDate: string;
            reason?: string;
        }) =>
            (
                await authenticatedAxiosInstance.post(
                    `${base(userPlanId)}/${input.feeId}/${input.action}`,
                    { from_date: input.fromDate, reason: input.reason }
                )
            ).data,
        onSuccess: () => {
            void queryClient.invalidateQueries({ queryKey: ['cpo-side-view'] });
            if (userId) {
                void queryClient.invalidateQueries({ queryKey: ['user-invoices', userId] });
                void queryClient.invalidateQueries({ queryKey: ['user-account-summary', userId] });
                void queryClient.invalidateQueries({ queryKey: ['user-account-ledger', userId] });
            }
        },
    });
};
