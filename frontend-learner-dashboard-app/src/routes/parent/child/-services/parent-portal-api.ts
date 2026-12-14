// Parent-portal ("My Child") API layer.
//
// Uses the shared authenticatedAxiosInstance — its interceptor attaches the JWT
// and the clientId / X-Institute-Id header, which is how the BFF derives the
// guardian and institute. We never send a parentUserId; the only id we pass is
// the childUserId, which the backend guard verifies is linked to the caller.

import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import {
  PARENT_PORTAL_SETTINGS,
  PARENT_PORTAL_CHILDREN,
  PARENT_PORTAL_CHILD_ATTENDANCE,
  PARENT_PORTAL_CHILD_INVOICES,
  PARENT_PORTAL_CHILD_BADGES,
  PARENT_PORTAL_CHILD_CERTIFICATES,
  PARENT_PORTAL_CHILD_SYLLABUS_COVERED,
} from "@/constants/urls";
import type { SyllabusCoveredBatch } from "@/services/syllabus-covered";
import { BASE_URL } from "@/constants/urls";
import type {
  ChildOverview,
  ParentChildSummary,
  ParentPortalSettings,
  IssuedCertificate,
  LearnerBadge,
  AttendanceReport,
  LiveSessionsGrouped,
  SubjectProgress,
  AssessmentHistory,
  ChildReportListItem,
} from "../-types/parent-child";

const PARENT_PORTAL_V1 = `${BASE_URL}/admin-core-service/parent-portal/v1`;

export async function fetchParentSettings(): Promise<ParentPortalSettings> {
  const { data } = await authenticatedAxiosInstance.get(PARENT_PORTAL_SETTINGS);
  return data;
}

export async function fetchChildren(): Promise<ParentChildSummary[]> {
  const { data } = await authenticatedAxiosInstance.get(PARENT_PORTAL_CHILDREN);
  return data ?? [];
}

export async function fetchChildOverview(childUserId: string): Promise<ChildOverview> {
  const { data } = await authenticatedAxiosInstance.get(
    `${PARENT_PORTAL_V1}/children/${childUserId}/overview`,
  );
  return data;
}

// ISO (yyyy-MM-dd) date N days before today — for a sensible attendance window.
function isoDaysAgo(days: number): string {
  const d = new Date();
  d.setDate(d.getDate() - days);
  return d.toISOString().slice(0, 10);
}

export async function fetchChildAttendance(
  childUserId: string,
  params?: { packageSessionId?: string; startDate?: string; endDate?: string },
): Promise<AttendanceReport> {
  // The backend defaults to only the last 30 days, which often shows little or
  // nothing for a parent. Default to a full year so attendance actually appears;
  // the backend computes present/total over whatever window we pass.
  const withWindow = {
    ...params,
    startDate: params?.startDate ?? isoDaysAgo(365),
    endDate: params?.endDate ?? new Date().toISOString().slice(0, 10),
  };
  const { data } = await authenticatedAxiosInstance.get(
    PARENT_PORTAL_CHILD_ATTENDANCE(childUserId),
    { params: withWindow },
  );
  return data;
}

export async function fetchChildUpcomingSessions(
  childUserId: string,
  packageSessionId?: string,
): Promise<LiveSessionsGrouped> {
  const { data } = await authenticatedAxiosInstance.get(
    `${PARENT_PORTAL_V1}/children/${childUserId}/live-sessions/upcoming`,
    { params: { packageSessionId } },
  );
  return data ?? [];
}

export async function fetchChildSubjectProgress(
  childUserId: string,
  packageSessionId?: string,
): Promise<SubjectProgress> {
  const { data } = await authenticatedAxiosInstance.get(
    `${PARENT_PORTAL_V1}/children/${childUserId}/progress/subjects`,
    { params: { packageSessionId } },
  );
  return data ?? [];
}

export async function fetchChildAssessments(
  childUserId: string,
  params?: { startDate?: string; endDate?: string },
): Promise<AssessmentHistory> {
  const { data } = await authenticatedAxiosInstance.get(
    `${PARENT_PORTAL_V1}/children/${childUserId}/assessments`,
    { params },
  );
  return data ?? null;
}

export async function fetchChildInvoices(childUserId: string): Promise<Record<string, unknown>[]> {
  const { data } = await authenticatedAxiosInstance.get(
    PARENT_PORTAL_CHILD_INVOICES(childUserId),
  );
  return data ?? [];
}

export async function fetchChildBadges(childUserId: string): Promise<LearnerBadge[]> {
  const { data } = await authenticatedAxiosInstance.get(
    PARENT_PORTAL_CHILD_BADGES(childUserId),
  );
  return data ?? [];
}

export interface ChildPoints {
  points: number;
  rank: number | null;
}

/** The child's engagement points (focused-activity minutes) + institute-wide rank. */
export async function fetchChildPoints(childUserId: string): Promise<ChildPoints> {
  const { data } = await authenticatedAxiosInstance.get(
    `${PARENT_PORTAL_V1}/children/${childUserId}/points`,
  );
  return data;
}

export async function fetchChildCertificates(childUserId: string): Promise<IssuedCertificate[]> {
  const { data } = await authenticatedAxiosInstance.get(
    PARENT_PORTAL_CHILD_CERTIFICATES(childUserId),
  );
  return data ?? [];
}

export interface ChildViewSessionResponse {
  childUserId: string;
  childName: string;
  accessToken: string;
  refreshToken?: string | null;
}

/**
 * Start a "view as my child" session. The backend runs the guardian guard and the
 * institute's allowViewAsChild gate, then mints a token that IS the child. 403 if
 * the gate is off or the child isn't linked.
 */
export async function startChildViewSession(childUserId: string): Promise<ChildViewSessionResponse> {
  const { data } = await authenticatedAxiosInstance.post(
    `${PARENT_PORTAL_V1}/children/${childUserId}/view-session`,
    {},
  );
  return data;
}

export interface AssistantAnswer {
  answer: string | null;
  available: boolean;
}

/**
 * Ask the parent AI assistant a free-form question about the child. The backend
 * runs the guardian guard and answers only from the child's own data. `available`
 * is false when the LLM isn't configured/reachable — the caller then falls back
 * to the on-device preset answers.
 */
export async function askChildAssistant(
  childUserId: string,
  question: string,
): Promise<AssistantAnswer> {
  const { data } = await authenticatedAxiosInstance.post(
    `${PARENT_PORTAL_V1}/children/${childUserId}/assistant`,
    { question },
  );
  return data;
}

export async function fetchChildReports(childUserId: string): Promise<ChildReportListItem[]> {
  const { data } = await authenticatedAxiosInstance.get(
    `${PARENT_PORTAL_V1}/children/${childUserId}/reports`,
  );
  return data ?? [];
}

export interface ChildReportDetail {
  process_id: string;
  status: string;
  report_version?: string;
  comprehensive_report?: unknown;
  report?: unknown;
  error_message?: string;
}

/**
 * Fetch a single staff-generated report. Uses the general student-analysis endpoint,
 * which is parent-accessible via the canAccess() guardian link leg (the guard verifies
 * the report's subject is the caller's linked child).
 */
export async function fetchChildReportDetail(processId: string): Promise<ChildReportDetail> {
  const { data } = await authenticatedAxiosInstance.get(
    `${BASE_URL}/admin-core-service/v1/student-analysis/report/${processId}`,
  );
  return data;
}

/** Feedback the child's tutors left visible after live classes, newest first. */
export interface ChildClassFeedback {
  id: string;
  class_title: string | null;
  class_date: string | null;
  teacher_name: string | null;
  feedback: string | null;
  topics_covered: string | null;
  improvement_areas: string | null;
  homework: string | null;
  created_at: string | null;
}

export async function fetchChildClassFeedback(childUserId: string): Promise<ChildClassFeedback[]> {
  const { data } = await authenticatedAxiosInstance.get(
    `${PARENT_PORTAL_V1}/children/${childUserId}/class-feedback`,
  );
  return data ?? [];
}

/**
 * Syllabus portions the child's batches covered, by date. Gated by the
 * institute's syllabus-tracking setting (NOT the parent-portal module list):
 * `{shown:false}` when it is off. Omit packageSessionId for every batch.
 */
export type ChildSyllabusCoveredResponse =
  | { shown: false }
  | { shown: true; batches: SyllabusCoveredBatch[] };

export async function fetchChildSyllabusCovered(
  childUserId: string,
  packageSessionId?: string,
): Promise<ChildSyllabusCoveredResponse> {
  const { data } = await authenticatedAxiosInstance.get(
    PARENT_PORTAL_CHILD_SYLLABUS_COVERED(childUserId),
    { params: packageSessionId ? { packageSessionId } : undefined },
  );
  if (!data || data.shown !== true) return { shown: false };
  const batches: SyllabusCoveredBatch[] = Array.isArray(data.batches)
    ? data.batches.map((b: SyllabusCoveredBatch) => ({
        ...b,
        days: Array.isArray(b?.days) ? b.days : [],
      }))
    : [];
  return { shown: true, batches };
}
