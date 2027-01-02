import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import { BASE_URL } from "@/constants/urls";
import { getInstituteId } from "@/constants/helper";
import { ASSESSMENT_SETTING_KEY } from "@/types/assessment-experience";

/**
 * Assessment folders (e.g. "English") that the institute groups its tests into.
 * Authored in the admin dashboard; turned on per institute under
 * Settings → Assessment Settings (ASSESSMENT_SETTING.assessmentFolders.enabled).
 */

export interface LearnerAssessmentFolder {
  id: string;
  name: string;
  description: string | null;
  image_url: string | null;
  display_order: number;
  /** Only the tests this learner can see, directly in this folder. */
  assessment_count: number;
  /** Subfolder-aware list only: tests in this folder and all its subfolders. */
  total_count?: number;
  /** Subfolder-aware list only: subfolders this learner sees inside it. */
  subfolder_count?: number;
  /** Tests open right now (subfolders included in the nested list). Absent on an older server. */
  live_count?: number;
  /** Tests that have not opened yet, counted like live_count. Absent on an older server. */
  upcoming_count?: number;
}

export interface LearnerFolderList {
  /** Top level: the folders to show. Inside a folder (nested): its subfolders. */
  folders: LearnerAssessmentFolder[];
  /** Visible tests that are in no folder ("Others"). */
  unfiled_count: number;
  /**
   * True when the server answered with subfolders. An older server ignores the request
   * and sends the flat list; then `parent` / `path` are missing and nothing nests.
   */
  nested?: boolean;
  /** Nested only: the open folder (null at the top level). */
  parent?: LearnerAssessmentFolder | null;
  /** Nested only: folders above the open one, top level first. */
  path?: LearnerAssessmentFolder[];
}

/** Search-param value of the "Others" folder. */
export const OTHERS_FOLDER_ID = "others";

const FLAG_CACHE_KEY = `${ASSESSMENT_SETTING_KEY}_FOLDERS_FLAG_V1`;
const ONE_DAY_MS = 24 * 60 * 60 * 1000;

const readFlag = (instituteId: string): boolean | null => {
  try {
    const raw = localStorage.getItem(`${FLAG_CACHE_KEY}:${instituteId}`);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as { ts: number; enabled: boolean };
    if (!parsed?.ts || Date.now() - parsed.ts > ONE_DAY_MS) return null;
    return parsed.enabled === true;
  } catch {
    return null;
  }
};

const writeFlag = (instituteId: string, enabled: boolean) => {
  try {
    localStorage.setItem(
      `${FLAG_CACHE_KEY}:${instituteId}`,
      JSON.stringify({ ts: Date.now(), enabled })
    );
  } catch {
    // Storage full / private mode: the flag is simply fetched again next time.
  }
};

/** Whether this institute shows its assessments in folders. Never throws. */
export async function getAssessmentFoldersEnabled(): Promise<boolean> {
  const instituteId = await getInstituteId();
  if (!instituteId) return false;
  const cached = readFlag(instituteId);
  if (cached !== null) return cached;
  try {
    const res = await authenticatedAxiosInstance.get<{
      data?: { assessmentFolders?: { enabled?: boolean } } | null;
    }>(`${BASE_URL}/admin-core-service/institute/setting/v1/get`, {
      params: { instituteId, settingKey: ASSESSMENT_SETTING_KEY },
    });
    const enabled = res.data?.data?.assessmentFolders?.enabled === true;
    writeFlag(instituteId, enabled);
    return enabled;
  } catch {
    return false;
  }
}

export async function fetchLearnerAssessmentFolders(params: {
  instituteId: string;
  batchIds: string[];
  userIds: string[];
  assessmentTypes: string[];
  /** The open folder whose subfolders are wanted; undefined = top level. */
  parentId?: string;
}): Promise<LearnerFolderList> {
  const res = await authenticatedAxiosInstance.post<LearnerFolderList>(
    `${BASE_URL}/assessment-service/assessment/folder/v1/learner/list`,
    {
      batch_ids: params.batchIds,
      user_ids: params.userIds,
      assessment_types: params.assessmentTypes,
      nested: true,
      parent_id: params.parentId ?? null,
    },
    { params: { instituteId: params.instituteId } }
  );
  const nested = res.data?.nested === true;
  return {
    folders: Array.isArray(res.data?.folders) ? res.data.folders : [],
    unfiled_count: res.data?.unfiled_count ?? 0,
    nested,
    parent: nested ? (res.data?.parent ?? null) : null,
    path: nested && Array.isArray(res.data?.path) ? res.data.path : [],
  };
}

/**
 * What a folder page shows, from the folder-list answer for that folder (or for the
 * top level, for "Others"). An older server's flat answer never nests.
 */
export function resolveFolderPage(
  data: LearnerFolderList | null | undefined,
  folderId: string
) {
  const isOthers = folderId === OTHERS_FOLDER_ID;
  const nested = !isOthers && data?.nested === true;
  const folder = nested
    ? (data?.parent ?? undefined)
    : data?.folders.find((f) => f.id === folderId);
  const subfolders = nested ? (data?.folders ?? []) : [];
  const path = nested ? (data?.path ?? []) : [];
  return {
    isOthers,
    folder,
    subfolders,
    path,
    /** Header count: every test under the folder (its subfolders included). */
    count: isOthers
      ? data?.unfiled_count
      : (folder?.total_count ?? folder?.assessment_count),
    /** Where Back goes: the folder above, or the top level (undefined). */
    backTo: path[path.length - 1]?.id as string | undefined,
    /** The folder's own tests (tabs + list); left out when it only holds subfolders. */
    showList: subfolders.length === 0 || !folder || folder.assessment_count > 0,
  };
}
