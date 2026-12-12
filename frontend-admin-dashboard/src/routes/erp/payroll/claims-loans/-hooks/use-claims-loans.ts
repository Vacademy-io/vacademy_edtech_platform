import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { getInstituteId } from '@/constants/helper';
import {
    ERP_KEY,
    actOnReimbursement,
    approveLoan,
    createLoan,
    fetchInstituteLoans,
    fetchInstituteReimbursements,
    hrKeys,
    rejectLoan,
} from '@/routes/erp/-shared/hr-service';
import type {
    EmployeeLoanDTO,
    ReimbursementDTO,
} from '@/routes/erp/my-hr/-components/my-hr-shared';

const STALE_MS = 30 * 1000;
const enabled = () => !!getInstituteId();

export const useInstituteClaims = (status?: string) =>
    useQuery({
        queryKey: hrKeys.claims(status),
        queryFn: async () => (await fetchInstituteReimbursements(status)) as ReimbursementDTO[],
        enabled: enabled(),
        staleTime: STALE_MS,
    });

export const useInstituteLoans = (status?: string) =>
    useQuery({
        queryKey: hrKeys.loans(status),
        queryFn: async () => (await fetchInstituteLoans(status)) as EmployeeLoanDTO[],
        enabled: enabled(),
        staleTime: STALE_MS,
    });

/** A decision changes both the queue and the employee's own My HR list. */
const useInvalidate = (kind: 'claims' | 'loans') => {
    const queryClient = useQueryClient();
    return () => {
        void queryClient.invalidateQueries({ queryKey: [...ERP_KEY, kind] });
        void queryClient.invalidateQueries({
            queryKey: [...ERP_KEY, kind === 'claims' ? 'my-reimbursements' : 'my-loans'],
        });
    };
};

export const useDecideClaim = () => {
    const invalidate = useInvalidate('claims');
    return useMutation({
        mutationFn: (v: { id: string; decision: 'APPROVED' | 'REJECTED'; reason?: string }) =>
            actOnReimbursement(v.id, {
                action: v.decision,
                ...(v.reason ? { rejection_reason: v.reason } : {}),
            }),
        onSuccess: invalidate,
    });
};

export const useDecideLoan = () => {
    const invalidate = useInvalidate('loans');
    return useMutation({
        mutationFn: (v: { id: string; decision: 'APPROVED' | 'REJECTED'; reason?: string }) =>
            v.decision === 'APPROVED' ? approveLoan(v.id) : rejectLoan(v.id, v.reason ?? ''),
        onSuccess: invalidate,
    });
};

export const useCreateLoan = () => {
    const invalidate = useInvalidate('loans');
    return useMutation({ mutationFn: createLoan, onSuccess: invalidate });
};
