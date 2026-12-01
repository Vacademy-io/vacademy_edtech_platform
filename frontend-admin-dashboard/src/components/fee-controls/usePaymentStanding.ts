/**
 * Where recorded payments stand for refunds and returns, asked of the server (which also says
 * what this user may do with each). Rows and sheets ask one payment at a time; the asks made
 * in the same moment go out as one request.
 */
import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import {
    MAX_STANDING_IDS,
    PAYMENT_STANDING_QUERY_KEY,
    fetchLearnerPaymentStandings,
    fetchPaymentStandings,
    type PaymentStanding,
} from '@/services/fee-controls';
import { useFeeControlMe, useFeeControls } from './useFeeControls';

type Waiter = { resolve: (row: PaymentStanding | null) => void; reject: (error: unknown) => void };
type Batch = { waiters: Map<string, Waiter[]>; timer: ReturnType<typeof setTimeout> };

const batches = new Map<string, Batch>();
/** Long enough to gather a page of rows mounting together, short enough not to be felt. */
const GATHER_MS = 20;

async function flush(instituteId: string, batch: Batch) {
    const ids = Array.from(batch.waiters.keys());
    for (let start = 0; start < ids.length; start += MAX_STANDING_IDS) {
        const chunk = ids.slice(start, start + MAX_STANDING_IDS);
        try {
            const rows = await fetchPaymentStandings(instituteId, chunk);
            const byId = new Map(rows.map((row) => [row.id, row]));
            // An id the server left out names no payment this user may see: that is an answer.
            chunk.forEach((id) =>
                batch.waiters.get(id)?.forEach((w) => w.resolve(byId.get(id) ?? null))
            );
        } catch (error) {
            chunk.forEach((id) => batch.waiters.get(id)?.forEach((w) => w.reject(error)));
        }
    }
}

/** One payment's standing; asks made within the same moment share a single request. */
export function loadPaymentStanding(
    instituteId: string,
    id: string
): Promise<PaymentStanding | null> {
    return new Promise((resolve, reject) => {
        let batch = batches.get(instituteId);
        if (!batch) {
            const created: Batch = {
                waiters: new Map(),
                timer: setTimeout(() => {
                    batches.delete(instituteId);
                    void flush(instituteId, created);
                }, GATHER_MS),
            };
            batch = created;
            batches.set(instituteId, batch);
        }
        const waiters = batch.waiters.get(id) ?? [];
        waiters.push({ resolve, reject });
        batch.waiters.set(id, waiters);
    });
}

/** True once refunds are on and the server has said this user has a part in them. */
function useStandingAllowed(): { instituteId: string; allowed: boolean } {
    const { instituteId, values } = useFeeControls();
    const { me, isKnown } = useFeeControlMe();
    return {
        instituteId,
        allowed:
            !!instituteId &&
            values.refunds &&
            isKnown &&
            (me.can_view_refunds || me.can_request_refund),
    };
}

/**
 * Where one payment stands. `id` is the payment's id, or the id of the fee receipt issued for
 * it (how a payment recorded against instalments is listed in Manage Payments). Nothing is
 * asked, and `standing` stays null, while refunds are off or this user has no part in them.
 */
export function usePaymentStanding(id: string | null | undefined) {
    const { instituteId, allowed } = useStandingAllowed();
    const query = useQuery({
        queryKey: [PAYMENT_STANDING_QUERY_KEY, instituteId, 'one', id ?? ''],
        queryFn: () => loadPaymentStanding(instituteId, id as string),
        enabled: allowed && !!id,
        staleTime: 60 * 1000,
        retry: false,
    });
    return { standing: query.data ?? null, isKnown: query.isSuccess };
}

/** A learner's paid and returned payments, however they were recorded, with where each stands. */
export function useLearnerPaymentStandings(userId: string | null | undefined) {
    const { instituteId, allowed } = useStandingAllowed();
    const query = useQuery({
        queryKey: [PAYMENT_STANDING_QUERY_KEY, instituteId, 'learner', userId ?? ''],
        queryFn: () => fetchLearnerPaymentStandings(instituteId, userId as string),
        enabled: allowed && !!userId,
        staleTime: 60 * 1000,
        retry: false,
    });
    const rows = useMemo(() => query.data ?? [], [query.data]);
    const byPaymentId = useMemo(
        () => new Map(rows.map((row) => [row.payment_log_id, row])),
        [rows]
    );
    /** Ids of refunds that were paid out: an account history line names one as its reference. */
    const refundIds = useMemo(
        () => new Set(rows.flatMap((row) => row.completed_refund_ids)),
        [rows]
    );
    return { rows, byPaymentId, refundIds, enabled: allowed && !!userId, query };
}
