import axios from "axios";
import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import { BASE_URL } from "@/constants/urls";

/**
 * The Survey module: a form a learner, a staff member or anyone with the public
 * link fills. Not an assessment: no attempt, timer or marks. Shapes mirror the
 * backend's snake_case JSON (admin_core_service features/survey).
 */

export type SurveyQuestionType =
  | "SINGLE_CHOICE"
  | "MULTI_CHOICE"
  | "DROPDOWN"
  | "RATING"
  | "SCALE"
  | "SHORT_TEXT"
  | "LONG_TEXT"
  | "DATE"
  | "EMAIL"
  | "PHONE"
  | "NUMBER"
  | "URL";

export interface SurveyOption {
  id: string;
  label: string;
  score?: number | null;
}

export interface SurveyQuestion {
  id: string;
  type: SurveyQuestionType;
  title: string;
  help_text?: string | null;
  required?: boolean;
  options?: SurveyOption[];
  min_select?: number | null;
  max_select?: number | null;
  scale_min?: number | null;
  scale_max?: number | null;
  scale_min_label?: string | null;
  scale_max_label?: string | null;
}

export interface SurveySection {
  id: string;
  title: string;
  description?: string | null;
  questions: SurveyQuestion[];
}

/** A survey as a respondent sees it. */
export interface RespondentSurvey {
  id: string;
  title: string;
  description?: string | null;
  thank_you_message?: string | null;
  anonymous: boolean;
  submitted?: boolean;
  allow_multiple?: boolean;
  sections: SurveySection[];
}

export interface AvailableSurvey {
  id: string;
  title: string;
  description?: string | null;
  anonymous: boolean;
  submitted: boolean;
  allow_multiple: boolean;
  ends_at?: string | null;
  question_count: number;
}

export interface SurveyAnswerIn {
  question_id: string;
  option_ids?: string[];
  text?: string;
  number?: number;
}

export interface SurveySubmitResponse {
  ok: boolean;
  thank_you_message?: string | null;
}

const RESPOND = `${BASE_URL}/admin-core-service/survey/v1/respond`;
const OPEN = `${BASE_URL}/admin-core-service/open/v1/survey`;

/** Surveys the signed-in user can fill. */
export async function fetchAvailableSurveys(
  instituteId: string,
): Promise<AvailableSurvey[]> {
  const { data } = await authenticatedAxiosInstance.get<AvailableSurvey[]>(
    `${RESPOND}/list`,
    { params: { instituteId } },
  );
  return data ?? [];
}

export async function fetchSurvey(
  instituteId: string,
  surveyId: string,
): Promise<RespondentSurvey> {
  const { data } = await authenticatedAxiosInstance.get<RespondentSurvey>(
    `${RESPOND}/${encodeURIComponent(surveyId)}`,
    { params: { instituteId } },
  );
  return data;
}

export async function submitSurvey(
  instituteId: string,
  surveyId: string,
  answers: SurveyAnswerIn[],
): Promise<SurveySubmitResponse> {
  const { data } = await authenticatedAxiosInstance.post<SurveySubmitResponse>(
    `${RESPOND}/${encodeURIComponent(surveyId)}/submit`,
    { answers },
    { params: { instituteId } },
  );
  return data;
}

// ── Public link: no sign-in, plain axios (no token, no refresh dance) ────────

export async function fetchPublicSurvey(slug: string): Promise<RespondentSurvey> {
  const { data } = await axios.get<RespondentSurvey>(
    `${OPEN}/${encodeURIComponent(slug)}`,
  );
  return data;
}

export async function submitPublicSurvey(
  slug: string,
  answers: SurveyAnswerIn[],
  website: string,
): Promise<SurveySubmitResponse> {
  const { data } = await axios.post<SurveySubmitResponse>(
    `${OPEN}/${encodeURIComponent(slug)}/submit`,
    { answers, website },
  );
  return data;
}

// ── Institute of the signed-in session ───────────────────────────────────────

/**
 * The institute this signed-in session belongs to, taken from the session itself.
 * The cached institute-details blob is filled in by the app shell after the page
 * mounts, so a page opened directly (reload, shared link) cannot rely on it.
 * Throws instead of calling the API without an institute.
 */
export async function currentInstituteId(): Promise<string> {
  const { getInstituteId } = await import("@/constants/helper");
  const id = await getInstituteId();
  if (!id) throw new Error("No institute found for this session");
  return id;
}

// ── Menu gate ────────────────────────────────────────────────────────────────

let menuCache: { instituteId: string; at: number; value: boolean } | null = null;
const MENU_CACHE_MS = 60_000;

/**
 * Whether the account menu should offer "Surveys": only when at least one
 * survey is open to this user, so an institute that never uses surveys never
 * shows the entry. Any failure counts as "none"; the menu must not break.
 */
export async function hasSurveysForMe(instituteId: string): Promise<boolean> {
  const now = Date.now();
  if (menuCache && menuCache.instituteId === instituteId && now - menuCache.at < MENU_CACHE_MS) {
    return menuCache.value;
  }
  let value = false;
  try {
    value = (await fetchAvailableSurveys(instituteId)).length > 0;
  } catch {
    value = false;
  }
  menuCache = { instituteId, at: now, value };
  return value;
}
