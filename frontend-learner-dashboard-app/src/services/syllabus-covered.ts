import { useQuery } from "@tanstack/react-query";
import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import { LEARNER_SYLLABUS_COVERED } from "@/constants/urls";
import { getInstituteId } from "@/utils/study-library/get-list-from-stores/getPackageSessionId";
import { readSyllabusTrackingEnabled } from "@/services/drip-schedule";

/**
 * "Covered in class": the syllabus portions a batch's staff marked as covered,
 * grouped by the date they were taught. Shared by the learner course page and
 * the parent portal; both endpoints return the same per-batch shape.
 *
 * Product rule: this is a plain record of what was taught and when. Never
 * derive a status ("behind", "on track") from it.
 */
export interface SyllabusCoveredItem {
  /** Where the portion sits in the syllabus, e.g. "Trimester 1 › Month 1 › Weeks 1-2". */
  unit?: string | null;
  portion: string;
}

export interface SyllabusCoveredDay {
  /** yyyy-MM-dd */
  date: string;
  items: SyllabusCoveredItem[];
}

export interface SyllabusCoveredBatch {
  package_session_id?: string;
  /** false when the batch has no syllabus plan yet */
  ready: boolean;
  syllabus?: string | null;
  covered?: number | null;
  total?: number | null;
  /** newest first; items in syllabus order */
  days: SyllabusCoveredDay[];
}

/** Learner endpoint: `{shown:false}` when the institute has the feature off. */
export type LearnerSyllabusCoveredResponse =
  | { shown: false }
  | ({ shown: true } & SyllabusCoveredBatch);

export async function fetchLearnerSyllabusCovered(
  packageSessionId: string,
): Promise<LearnerSyllabusCoveredResponse> {
  const instituteId = await getInstituteId();
  const { data } = await authenticatedAxiosInstance.get<LearnerSyllabusCoveredResponse>(
    LEARNER_SYLLABUS_COVERED,
    { params: { instituteId, packageSessionId } },
  );
  if (!data || data.shown !== true) return { shown: false };
  return { ...data, days: Array.isArray(data.days) ? data.days : [] };
}

const COVERED_STALE_MS = 5 * 60 * 1000;

/**
 * The learner's "Covered in class" record for one batch. Fails closed: a 403
 * (not in that batch) or any other error leaves `data` undefined, so callers
 * gating on `data?.shown` simply don't show the feature.
 */
export function useLearnerSyllabusCovered(
  packageSessionId: string | null | undefined,
  enabled = true,
) {
  // Institutes without syllabus tracking (per the cached settings) make no call.
  const tracking = useQuery({
    queryKey: ["drip-syllabus-tracking-enabled"],
    queryFn: readSyllabusTrackingEnabled,
    staleTime: COVERED_STALE_MS,
    enabled: enabled && !!packageSessionId,
  });
  return useQuery({
    queryKey: ["syllabus-covered", "learner", packageSessionId ?? ""],
    queryFn: () => fetchLearnerSyllabusCovered(packageSessionId!),
    enabled: enabled && !!packageSessionId && tracking.data === true,
    staleTime: COVERED_STALE_MS,
    retry: false,
  });
}
