import { useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import {
    CLASS_NOTES_CONTINUE,
    CLASS_NOTES_LOG,
    CLASS_NOTES_START_SITTING,
    GET_SLIDES,
    classNotesInkUrl,
    classNotesShareUrl,
    classNotesSittingProgressUrl,
} from '@/constants/urls';

/**
 * Class notes (Teach mode) — staff API. One record per (batch, lecture slide):
 * the ink the teacher wrote, where the class stopped and each sitting.
 * Payloads are snake_case, matching admin_core_service class-notes/v1.
 */

export interface ClassInkPage {
    /** 0-based deck slide index. */
    page_key: number;
    strokes_json: string;
}

export interface ClassSitting {
    id?: string | null;
    teacher_user_id: string | null;
    started_at: string | null;
    ended_at: string | null;
    /** 0-based deck slides. */
    from_slide: number;
    to_slide: number;
}

export interface ClassRecord {
    exists: true;
    id: string;
    institute_id: string;
    package_session_id: string;
    slide_id: string;
    chapter_id: string | null;
    sub_org_id: string | null;
    /** Flat build-step index in the deck. */
    position_index: number;
    /** 0-based deck slide. */
    position_slide: number;
    total_slides: number | null;
    max_slide_reached: number;
    shared_with_learners: boolean;
    last_taught_at: string | null;
    ink: ClassInkPage[];
    sittings: ClassSitting[];
}

export interface StartedSitting extends ClassRecord {
    sitting_id: string;
}

export interface StartSittingRequest {
    institute_id: string;
    package_session_id: string;
    slide_id: string;
    chapter_id: string | null;
    total_slides: number;
}

export interface ClassLogEntry {
    id: string;
    slide_id: string;
    slide_title: string | null;
    chapter_id: string | null;
    position_index: number;
    position_slide: number;
    total_slides: number | null;
    max_slide_reached: number;
    shared_with_learners: boolean;
    last_taught_at: string | null;
    sittings: ClassSitting[];
}

export const startClassSitting = async (body: StartSittingRequest): Promise<StartedSitting> => {
    const response = await authenticatedAxiosInstance.post<StartedSitting>(
        CLASS_NOTES_START_SITTING,
        body
    );
    return response.data;
};

export const saveClassSittingProgress = async (
    sittingId: string,
    body: { position_index: number; position_slide: number }
): Promise<void> => {
    await authenticatedAxiosInstance.put(classNotesSittingProgressUrl(sittingId), body);
};

export const saveClassInk = async (
    recordId: string,
    pageKey: number,
    strokesJson: string
): Promise<void> => {
    await authenticatedAxiosInstance.put(classNotesInkUrl(recordId, pageKey), {
        strokes_json: strokesJson,
    });
};

export const setClassNotesShared = async (recordId: string, shared: boolean): Promise<void> => {
    await authenticatedAxiosInstance.put(classNotesShareUrl(recordId), { shared });
};

export const fetchClassLog = async (
    instituteId: string,
    packageSessionId: string
): Promise<ClassLogEntry[]> => {
    const response = await authenticatedAxiosInstance.get<ClassLogEntry[]>(CLASS_NOTES_LOG, {
        params: { instituteId, packageSessionId },
    });
    return Array.isArray(response.data) ? response.data : [];
};

export const classLogQueryKey = (instituteId: string, packageSessionId: string) =>
    ['CLASS_NOTES_LOG', instituteId, packageSessionId] as const;

export const useClassLog = (instituteId: string, packageSessionId: string, enabled: boolean) =>
    useQuery({
        queryKey: classLogQueryKey(instituteId, packageSessionId),
        queryFn: () => fetchClassLog(instituteId, packageSessionId),
        enabled: enabled && !!instituteId && !!packageSessionId,
        // Always show what was actually taught, not a cached copy.
        staleTime: 0,
    });

/**
 * Which lecture slides of a chapter are PDFs. The class log does not carry the
 * lecture's type, and a PDF is taught page by page, so the log asks the
 * chapter's slide list (the same call the slides screen makes) to word its
 * rows as "pages" instead of "slides".
 */
export const fetchPdfSlideIds = async (chapterId: string): Promise<string[]> => {
    const response = await authenticatedAxiosInstance.get<
        Array<{ id?: string; source_type?: string; document_slide?: { type?: string } | null }>
    >(GET_SLIDES, { params: { chapterId } });
    const slides = Array.isArray(response.data) ? response.data : [];
    return pdfSlideIdsOf(slides);
};

export const pdfSlideIdsOf = (
    slides: Array<{ id?: string; source_type?: string; document_slide?: { type?: string } | null }>
): string[] =>
    slides
        .filter(
            (slide) => slide?.source_type === 'DOCUMENT' && slide.document_slide?.type === 'PDF'
        )
        .map((slide) => slide.id || '')
        .filter(Boolean);

/** Where a lecture sits in ONE batch: the ids the slides page needs to open it there. */
export interface ContinuePlace {
    package_session_id: string | null;
    batch_name: string | null;
    course_id: string | null;
    course_name: string | null;
    level_id: string | null;
    level_name: string | null;
    session_id: string | null;
    session_name: string | null;
    subject_id: string | null;
    subject_name: string | null;
    module_id: string | null;
    module_name: string | null;
    chapter_id: string | null;
    chapter_name: string | null;
    slide_id: string | null;
    slide_title: string | null;
    slide_type: string | null;
    /** "PPT_ANIM", "PDF", ... for a document slide; null otherwise. */
    document_type: string | null;
}

/** A lecture this teacher has taught. */
export interface ContinueRecentItem extends ContinuePlace {
    record_id: string;
    position_index: number;
    position_slide: number;
    total_slides: number | null;
    max_slide_reached: number;
    finished: boolean;
    last_taught_at: string | null;
    shared_with_learners: boolean;
}

/** The lecture after a batch's finished one. */
export interface ContinueNextItem extends ContinuePlace {
    after_chapter_name: string | null;
    after_slide_id: string | null;
    after_slide_title: string | null;
}

export interface ContinueTeaching {
    recent: ContinueRecentItem[];
    next: ContinueNextItem[];
}

export const fetchContinueTeaching = async (instituteId: string): Promise<ContinueTeaching> => {
    const response = await authenticatedAxiosInstance.get<ContinueTeaching>(CLASS_NOTES_CONTINUE, {
        params: { instituteId },
    });
    return {
        recent: Array.isArray(response.data?.recent) ? response.data.recent : [],
        next: Array.isArray(response.data?.next) ? response.data.next : [],
    };
};

export const CONTINUE_TEACHING_QUERY_KEY = 'CLASS_NOTES_CONTINUE';

/** The dashboard's "Continue teaching" card. Never retried: a failure just hides the card. */
export const useContinueTeaching = (instituteId: string) =>
    useQuery({
        queryKey: [CONTINUE_TEACHING_QUERY_KEY, instituteId],
        queryFn: () => fetchContinueTeaching(instituteId),
        enabled: !!instituteId,
        retry: false,
        staleTime: 0,
    });
