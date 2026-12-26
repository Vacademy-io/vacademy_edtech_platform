import { useMemo, useSyncExternalStore } from "react";
import { useQuery } from "@tanstack/react-query";
import { useRouterState } from "@tanstack/react-router";
import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import { CLASS_NOTES_LEARNER_RECORD } from "@/constants/urls";
import { useContentStore } from "@/stores/study-library/chapter-sidebar-store";
import { getPackageSessionId } from "@/utils/study-library/get-list-from-stores/getPackageSessionId";
import { buildInkPages, type InkStroke } from "./ink-renderer";

/** GET /admin-core-service/class-notes/v1/learner/record */
export interface LearnerClassRecordResponse {
  available: boolean;
  total_slides?: number | null;
  /** 0-based deck slide. */
  max_slide_reached?: number | null;
  last_taught_at?: string | number | null;
  ink?: { page_key: number; strokes_json: string }[] | null;
  /** Present (true) only when the institute shows decks to learners as pages. */
  pages_view?: boolean | null;
}

export interface ClassNotes {
  totalSlides: number | null;
  /** 0-based deck slide the class got up to. */
  maxSlideReached: number | null;
  lastTaughtAt: string | number | null;
  /** 0-based deck slide → strokes. Slides with no ink are absent. */
  inkBySlide: Map<number, InkStroke[]>;
}

export async function fetchLearnerClassRecord(
  packageSessionId: string,
  slideId: string
): Promise<LearnerClassRecordResponse> {
  const { data } = await authenticatedAxiosInstance.get<LearnerClassRecordResponse>(
    CLASS_NOTES_LEARNER_RECORD,
    { params: { packageSessionId, slideId } }
  );
  return data;
}

const asId = (value: unknown): string | undefined =>
  typeof value === "string" && value.trim() !== "" ? value : undefined;

const asNumber = (value: unknown): number | null =>
  typeof value === "number" && Number.isFinite(value) ? value : null;

const subscribeOnline = (onChange: () => void) => {
  window.addEventListener("online", onChange);
  window.addEventListener("offline", onChange);
  return () => {
    window.removeEventListener("online", onChange);
    window.removeEventListener("offline", onChange);
  };
};
const isOnlineNow = () => (typeof navigator !== "undefined" ? navigator.onLine !== false : true);

/**
 * The batch is resolved the way the neighbouring slides do it: `sessionId` from
 * the route, then the course the store says is open, then the one cached at login.
 */
export function useLearnerBatchId(): string | undefined {
  const search = useRouterState({
    select: (state) => state.location.search as Record<string, unknown>,
  });
  const { currentPackageSessionId } = useContentStore();
  const fromRoute =
    asId(search.sessionId) ?? asId(search.packageSessionId) ?? asId(currentPackageSessionId);

  // Same key and source as the slides route, so this is normally a cache hit.
  const cached = useQuery({
    queryKey: ["packageSessionId"],
    queryFn: getPackageSessionId,
    enabled: !fromRoute,
  });
  return fromRoute ?? asId(cached.data);
}

/** While the pages view is on, notes are re-read this often so new ink shows up. */
const PAGES_VIEW_REFRESH_MS = 60_000;

function useLearnerRecordQuery(slideId: string | undefined) {
  const packageSessionId = useLearnerBatchId();
  const online = useSyncExternalStore(subscribeOnline, isOnlineNow, () => true);

  const record = useQuery({
    queryKey: ["class-notes-learner-record", packageSessionId ?? "", slideId ?? ""],
    queryFn: () => fetchLearnerClassRecord(packageSessionId as string, slideId as string),
    enabled: online && !!slideId && !!packageSessionId,
    // Optional extra: a failure just means no class notes, so do not retry or
    // refetch on focus. Only the pages view polls, so the teacher's newest ink
    // reaches learners who keep the lesson open.
    retry: false,
    refetchOnWindowFocus: false,
    refetchInterval: (query) =>
      query.state.data?.pages_view === true ? PAGES_VIEW_REFRESH_MS : false,
  });
  return { record, online, packageSessionId };
}

/**
 * Whether this deck should open as stacked pages instead of the player:
 * "loading" until the answer is known (or there is no way to know yet),
 * then true/false. Any failure, offline, or no batch → false (the player).
 */
export function useClassNotesPagesView(slideId: string | undefined): boolean | "loading" {
  const { record, online, packageSessionId } = useLearnerRecordQuery(slideId);
  if (!online || !slideId || !packageSessionId) return false;
  if (record.isPending && record.fetchStatus !== "idle") return "loading";
  return record.isSuccess && record.data.pages_view === true;
}

/**
 * The class notes for this deck slide and the learner's current batch, or null.
 *
 * Null covers every "nothing to show" case alike — not shared, not taught yet,
 * still loading, request failed, offline, no batch known — so the player only
 * ever has two states: exactly as it was, or with class notes.
 */
export function useClassNotes(slideId: string | undefined): ClassNotes | null {
  const { record, online } = useLearnerRecordQuery(slideId);

  const data = record.isSuccess ? record.data : undefined;
  return useMemo(() => {
    if (!online || !data || data.available !== true) return null;
    return {
      totalSlides: asNumber(data.total_slides),
      maxSlideReached: asNumber(data.max_slide_reached),
      lastTaughtAt:
        typeof data.last_taught_at === "string" || typeof data.last_taught_at === "number"
          ? data.last_taught_at
          : null,
      inkBySlide: buildInkPages(data.ink),
    };
  }, [online, data]);
}
