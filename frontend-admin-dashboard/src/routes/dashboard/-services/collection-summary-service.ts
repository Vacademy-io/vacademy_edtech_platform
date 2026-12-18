import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { GET_PAYMENT_COLLECTION_SUMMARY } from '@/constants/urls';
import { getBrowserTimezoneOrUndefined } from '@/utils/timezone';

export interface CollectionDailyPoint {
    /** YYYY-MM-DD in the viewer's own zone (see `browserTimeZone`), not UTC. */
    date: string;
    amount: number;
    count: number;
}

export interface CollectionSummary {
    total_amount: number;
    total_count: number;
    currency: string | null;
    daily: CollectionDailyPoint[];
}

export interface CollectionSummaryRequest {
    institute_id: string;
    /** Optional — scope to one sub-org (sums that sub-org's collected payments). */
    sub_org_id?: string;
    /** Optional ISO local date-time (YYYY-MM-DDTHH:mm:ss); omit for all-time. */
    start_date_in_utc?: string;
    end_date_in_utc?: string;
    /** IANA zone the per-day series is bucketed in. Backend falls back to UTC when absent. */
    time_zone?: string;
}

/**
 * The zone the per-day buckets should be cut in. payment_log.created_at is a UTC instant, so
 * without this the backend split days on UTC midnight and a payment taken at 00:30 IST was charted
 * under the previous day. Undefined on the rare runtime with no Intl, or when the detected zone
 * can't be canonicalised — the backend then keeps its UTC default rather than receiving a value
 * its `AT TIME ZONE ?` bind would reject (that raised 511s for admins whose browser reports the
 * legacy `Asia/Calcutta`; see @/utils/timezone).
 */
const browserTimeZone = getBrowserTimezoneOrUndefined;

export async function fetchCollectionSummary(
    request: CollectionSummaryRequest
): Promise<CollectionSummary> {
    const res = await authenticatedAxiosInstance.post(GET_PAYMENT_COLLECTION_SUMMARY, {
        ...request,
        time_zone: request.time_zone ?? browserTimeZone(),
    });
    const d = (res.data ?? {}) as Partial<CollectionSummary>;
    return {
        total_amount: typeof d.total_amount === 'number' ? d.total_amount : 0,
        total_count: typeof d.total_count === 'number' ? d.total_count : 0,
        currency: d.currency ?? null,
        daily: Array.isArray(d.daily) ? d.daily : [],
    };
}
