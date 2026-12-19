import { useEffect, useMemo, useState, useSyncExternalStore } from "react";
import { useQueries, useQuery } from "@tanstack/react-query";
import { getInstituteId } from "@/constants/helper";
import { getUserId } from "@/constants/getUserId";
import { getStudentDisplaySettings } from "@/services/student-display-settings";
import { shouldHidePaidPurchaseUI } from "@/utils/ios-iap-compliance";
import { fetchMyDues, fetchMyInvoiceReceipts, fetchMyLedger, fetchPlanDetails } from "./fees-api";
import {
  buildFeePlans,
  buildReceipts,
  isFeesEnabledBySettings,
  onlinePayFor,
  planCurrency,
  type FeeDueRow,
  type FeePlan,
  type OnlinePay,
  type PlanDetailsRow,
  type Receipt,
} from "./fees-model";

export const FEES_QUERY_ROOT = "learner-fees";

const subscribeOnline = (onChange: () => void) => {
  window.addEventListener("online", onChange);
  window.addEventListener("offline", onChange);
  return () => {
    window.removeEventListener("online", onChange);
    window.removeEventListener("offline", onChange);
  };
};
const isOnlineNow = () => (typeof navigator !== "undefined" ? navigator.onLine !== false : true);
export const useIsOnline = () => useSyncExternalStore(subscribeOnline, isOnlineNow, () => true);

export function useFeeIdentity(): { instituteId: string | undefined; userId: string | undefined } {
  const [ids, setIds] = useState<{ instituteId?: string; userId?: string }>({});
  useEffect(() => {
    let cancelled = false;
    Promise.all([getInstituteId(), getUserId()]).then(
      ([instituteId, userId]) => {
        if (!cancelled) setIds({ instituteId: instituteId ?? undefined, userId: userId ?? undefined });
      },
      () => undefined
    );
    return () => {
      cancelled = true;
    };
  }, []);
  return { instituteId: ids.instituteId, userId: ids.userId };
}

const NO_ROWS: FeeDueRow[] = [];

export interface FeeDues {
  /**
   * True only when Fees should exist for this learner: the institute has
   * switched Fees on, they have fee-plan installments, the device is online,
   * and this is not a build that hides paid surfaces. Every other case — not
   * switched on, none, loading, failed, offline — is false, so the entry points
   * add nothing.
   */
  show: boolean;
  rows: FeeDueRow[];
  instituteId: string | undefined;
  userId: string | undefined;
  /** The dues request is in its first flight (the screen shows a loader; entry points show nothing). */
  loading: boolean;
}

/**
 * The learner's fee-plan installments, shared (one cached request) by the
 * sidebar entry, the dashboard card and the Fees screen.
 */
export function useFeeDues(): FeeDues {
  const { instituteId, userId } = useFeeIdentity();
  const online = useIsOnline();
  // Same rule as the one-off dues card: builds that hide paid surfaces do not even ask.
  const hidePaid = shouldHidePaidPurchaseUI();
  // The institute's switch comes first. This is the app's own resolved copy of
  // the student display settings (its cache, else the one request every page
  // already makes), so asking costs nothing extra.
  const settings = useQuery({
    queryKey: [FEES_QUERY_ROOT, "display-settings", instituteId ?? ""],
    queryFn: () => getStudentDisplaySettings(false),
    enabled: !!instituteId && !hidePaid,
    staleTime: 5 * 60_000,
    retry: false,
  });
  const enabledByInstitute = settings.isSuccess && isFeesEnabledBySettings(settings.data);
  // Fee data is asked for ONLY once the institute is known to have opted in: a
  // learner of any other institute never makes this request.
  const dues = useQuery({
    queryKey: [FEES_QUERY_ROOT, "dues", instituteId ?? ""],
    queryFn: () => fetchMyDues(instituteId as string),
    enabled: !!instituteId && online && !hidePaid && enabledByInstitute,
    staleTime: 60_000,
    retry: false,
    refetchOnWindowFocus: false,
  });
  const rows = dues.isSuccess && dues.data.length ? dues.data : NO_ROWS;
  const show = !hidePaid && online && enabledByInstitute && rows.length > 0;
  // Still finding out: the institute's switch is not known yet, or it is on and the dues are on their way.
  const loading =
    !hidePaid && online && (!instituteId || settings.isPending || (enabledByInstitute && dues.isPending));
  return { show, rows: show ? rows : NO_ROWS, instituteId, userId, loading };
}

export interface FeesData {
  plans: FeePlan[];
  currencyOf: (planId: string) => string;
  payOf: (planId: string) => OnlinePay;
  inviteNameOf: (planId: string) => string;
  receipts: Receipt[];
  receiptsLoading: boolean;
}

/** Everything the Fees screen (and the dashboard card) shows, derived from the shared dues. */
export function useFeesData(dues: FeeDues, options: { withReceipts: boolean }): FeesData {
  const { rows, instituteId, userId } = dues;
  const planIds = useMemo(
    () => [...new Set(rows.map((row) => row.user_plan_id).filter((id): id is string => !!id))],
    [rows]
  );
  const details = useQueries({
    queries: planIds.map((id) => ({
      queryKey: [FEES_QUERY_ROOT, "plan", id],
      queryFn: () => fetchPlanDetails(id),
      staleTime: 5 * 60_000,
      retry: false,
      refetchOnWindowFocus: false,
    })),
  });
  const detailsById = useMemo(() => {
    const map = new Map<string, { data: PlanDetailsRow | null; loaded: boolean }>();
    planIds.forEach((id, index) => {
      const query = details[index];
      map.set(id, { data: query?.isSuccess ? query.data : null, loaded: !!query && !query.isPending });
    });
    return map;
    // The query objects change identity every render; their data/status is what matters.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [planIds, details.map((q) => `${q.status}:${q.dataUpdatedAt}`).join("|")]);

  const invoices = useQuery({
    queryKey: [FEES_QUERY_ROOT, "invoice-receipts", instituteId ?? "", userId ?? ""],
    queryFn: () => fetchMyInvoiceReceipts(userId as string, instituteId as string),
    enabled: options.withReceipts && dues.show && !!instituteId && !!userId,
    staleTime: 60_000,
    retry: false,
    refetchOnWindowFocus: false,
  });
  const ledger = useQuery({
    queryKey: [FEES_QUERY_ROOT, "ledger", instituteId ?? ""],
    queryFn: () => fetchMyLedger(instituteId as string),
    enabled: options.withReceipts && dues.show && !!instituteId,
    staleTime: 60_000,
    retry: false,
    refetchOnWindowFocus: false,
  });

  return useMemo(() => {
    const inviteNames: Record<string, string> = {};
    detailsById.forEach((entry, id) => {
      const name = entry.data?.enroll_invite?.name;
      if (typeof name === "string" && name.trim()) inviteNames[id] = name.trim();
    });
    return {
      plans: buildFeePlans(rows, new Date(), inviteNames),
      currencyOf: (planId: string) => planCurrency(detailsById.get(planId)?.data),
      payOf: (planId: string) => {
        const entry = detailsById.get(planId);
        return onlinePayFor(entry?.data, !!entry?.loaded);
      },
      inviteNameOf: (planId: string) => inviteNames[planId] ?? "",
      receipts: buildReceipts(invoices.data, ledger.data, [...detailsById.values()].map((entry) => entry.data)),
      receiptsLoading: options.withReceipts && invoices.isPending && invoices.fetchStatus !== "idle",
    };
  }, [rows, detailsById, invoices.data, invoices.isPending, invoices.fetchStatus, ledger.data, options.withReceipts]);
}
