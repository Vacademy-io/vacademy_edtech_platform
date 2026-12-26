import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { getInstituteId } from '@/constants/helper';
import { BASE_URL, GET_CATALOGUE_TAGS } from '@/constants/urls';

export type FreePreviewKind = 'VIDEO' | 'AUDIO' | 'SCORM' | 'PDF' | 'DOC' | 'HTML';

export interface FreePreviewMark {
    slide_id: string;
    /** Minutes of a video or pages of a PDF; empty: the whole lesson. */
    limit_value?: number | null;
}

export interface FreePreviewChoice {
    slide_id: string;
    title: string;
    /** Absent for a lesson that cannot be a free preview (tests, assignments…). */
    kind?: FreePreviewKind | null;
    chapter_id: string;
    chapter_name?: string | null;
    module_name?: string | null;
    subject_name?: string | null;
    duration_millis?: number | null;
    total_pages?: number | null;
}

export interface FreePreviewView {
    /** Every free lesson of the course, in any batch. */
    lessons: FreePreviewMark[];
    /** The shown batch's lessons, in order. */
    choices: FreePreviewChoice[];
    course_public: boolean;
    /** People in the last 30 days. */
    funnel: { page_visitors: number; preview_visitors: number; leads: number; enrolled: number };
}

export interface FreePreviewChanges {
    set: FreePreviewMark[];
    remove: string[];
}

const url = (courseId: string) => `${BASE_URL}/admin-core-service/free-preview/v1/course/${courseId}`;

export const freePreviewQuery = (courseId: string, packageSessionId: string) => ({
    queryKey: ['free-preview', courseId, packageSessionId],
    queryFn: async () => {
        const { data } = await authenticatedAxiosInstance.get<FreePreviewView>(url(courseId), {
            params: { instituteId: getInstituteId(), packageSessionId },
        });
        return data;
    },
    staleTime: 30_000,
    retry: 1,
});

export const saveFreePreview = async (
    courseId: string,
    packageSessionId: string,
    changes: FreePreviewChanges
): Promise<FreePreviewView> => {
    // Shortening a PDF happens while saving, so this can take longer than a usual save.
    const { data } = await authenticatedAxiosInstance.put<FreePreviewView>(url(courseId), changes, {
        params: { instituteId: getInstituteId(), packageSessionId },
        timeout: 120_000,
    });
    return data;
};

/** The tag of the institute's website, for the course's public address. Null without a site. */
export const fetchCatalogueTag = async (): Promise<string | null> => {
    const { data } = await authenticatedAxiosInstance.get<Array<{ tag_name?: string; status?: string; is_default?: boolean }>>(
        GET_CATALOGUE_TAGS(getInstituteId() ?? '')
    );
    const sites = (Array.isArray(data) ? data : []).filter((s) => s?.tag_name && (s.status ?? 'ACTIVE') === 'ACTIVE');
    return (sites.find((s) => s.is_default) ?? sites[0])?.tag_name ?? null;
};
