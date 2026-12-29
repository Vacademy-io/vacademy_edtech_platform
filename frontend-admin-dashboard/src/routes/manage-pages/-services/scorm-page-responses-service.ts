import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';

/**
 * What website visitors answered in a scormViewer section's package, when the
 * section has "Save visitors' answers" on (admin-core ScormPageResponseAdminController).
 */
const LIST_URL = `${BASE_URL}/admin-core-service/scorm-page-response/v1/list`;

export interface ScormPageAnswer {
    key: string;
    question: string;
    response: string | null;
    result: string | null;
}

export interface ScormPageResponseRow {
    id: string;
    created_at: number | null;
    updated_at: number | null;
    completion_status: string | null;
    success_status: string | null;
    score_raw: number | null;
    answers: ScormPageAnswer[];
}

export interface ScormPageResponsePage {
    content: ScormPageResponseRow[];
    page_no: number;
    page_size: number;
    total_elements: number;
    total_pages: number;
    last: boolean;
    /** Questions seen on this page of responses, in first-seen order. */
    questions: { key: string; question: string }[];
}

export async function fetchScormPageResponses(
    instituteId: string,
    launchUrl: string,
    pageNo: number,
    pageSize: number
): Promise<ScormPageResponsePage> {
    const { data } = await authenticatedAxiosInstance.get<ScormPageResponsePage>(LIST_URL, {
        params: { instituteId, launchUrl, pageNo, pageSize },
    });
    return data;
}
