import { isAxiosError } from 'axios';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import {
    ADD_CHAPTER,
    ADD_UPDATE_DOCUMENT_SLIDE,
    COPY_SLIDE,
    CLASS_BOARD_STAFF_BOARDS,
    CLASS_BOARD_STAFF_SLIDE_BOARDS,
    classBoardSceneUrl,
    classBoardUrl,
} from '@/constants/urls';
import { TokenKey } from '@/constants/auth/tokens';
import { getTokenDecodedData, getTokenFromCookie } from '@/lib/auth/sessionUtility';
import { UploadFileInS3 } from '@/services/upload_file';
import type { PresentationSlidePayload } from '@/components/common/class-board/board-export';
import type { BoardSendResult } from '@/components/common/class-board/board-save';

/**
 * Class board — staff API (admin_core_service class-board/v1). Many named
 * boards per batch; the scene is saved apart from the list, with optimistic
 * versions. Payloads are snake_case.
 */

export interface ClassBoardItem {
    id: string;
    name: string;
    shared_with_learners: boolean;
    version: number;
    updated_at: string | null;
    updated_by: string | null;
    created_at: string | null;
}

export interface ClassBoardDetail extends ClassBoardItem {
    /** Null until the first save. */
    scene_json: string | null;
}

export const classBoardsQueryKey = (instituteId: string, packageSessionId: string) =>
    ['CLASS_BOARDS', instituteId, packageSessionId] as const;

export const classBoardQueryKey = (boardId: string) => ['CLASS_BOARD', boardId] as const;

/** A batch's boards, most recently updated first. */
export const fetchClassBoards = async (
    instituteId: string,
    packageSessionId: string
): Promise<ClassBoardItem[]> => {
    const response = await authenticatedAxiosInstance.get<ClassBoardItem[]>(
        CLASS_BOARD_STAFF_BOARDS,
        { params: { instituteId, packageSessionId } }
    );
    return Array.isArray(response.data) ? response.data : [];
};

/** A board that holds a given slide (GET staff/slide-boards). */
export interface SlideBoardItem {
    id: string;
    name: string;
    /** When the board was last used (saved). */
    updated_at: string | null;
    package_session_id?: string | null;
    batch_name?: string | null;
}

export const slideBoardsQueryKey = (instituteId: string, slideId: string) =>
    ['CLASS_BOARD_SLIDE_BOARDS', instituteId, slideId] as const;

/** Boards that hold this slide, most recently used first, limited to what this user may open. */
export const fetchSlideBoards = async (
    instituteId: string,
    slideId: string
): Promise<SlideBoardItem[]> => {
    const response = await authenticatedAxiosInstance.get<SlideBoardItem[]>(
        CLASS_BOARD_STAFF_SLIDE_BOARDS,
        { params: { instituteId, slideId } }
    );
    return Array.isArray(response.data) ? response.data : [];
};

export const createClassBoard = async (body: {
    institute_id: string;
    package_session_id: string;
    name: string;
}): Promise<ClassBoardItem> => {
    const response = await authenticatedAxiosInstance.post<ClassBoardItem>(
        CLASS_BOARD_STAFF_BOARDS,
        body
    );
    return response.data;
};

export const fetchClassBoard = async (boardId: string): Promise<ClassBoardDetail> => {
    const response = await authenticatedAxiosInstance.get<ClassBoardDetail>(classBoardUrl(boardId));
    return response.data;
};

export const updateClassBoard = async (
    boardId: string,
    body: { name?: string; shared?: boolean }
): Promise<ClassBoardItem> => {
    const response = await authenticatedAxiosInstance.put<ClassBoardItem>(
        classBoardUrl(boardId),
        body
    );
    return response.data;
};

export const deleteClassBoard = async (boardId: string): Promise<void> => {
    await authenticatedAxiosInstance.delete(classBoardUrl(boardId));
};

/**
 * Saves the scene from `baseVersion`. "Someone else saved" (409) and "too big"
 * (413) are answers, not failures; anything else rejects so the saver retries.
 */
export const saveClassBoardScene = async (
    boardId: string,
    sceneJson: string,
    baseVersion: number
): Promise<BoardSendResult> => {
    try {
        const response = await authenticatedAxiosInstance.put<{ version: number }>(
            classBoardSceneUrl(boardId),
            { scene_json: sceneJson, base_version: baseVersion }
        );
        return { kind: 'saved', version: response.data.version };
    } catch (error) {
        if (isAxiosError(error) && error.response) {
            if (error.response.status === 409) {
                const data = error.response.data as { version?: number } | undefined;
                return {
                    kind: 'conflict',
                    version: typeof data?.version === 'number' ? data.version : baseVersion,
                };
            }
            if (error.response.status === 413) return { kind: 'too_big' };
            // The board was deleted elsewhere: the same choice applies (the
            // teacher can keep the local scene as a new board).
            if (error.response.status === 404) return { kind: 'conflict', version: baseVersion };
        }
        throw error;
    }
};

// ---- Save to lecture --------------------------------------------------------
// A board (or a selection) saved as a normal whiteboard slide: the same upload
// and the same add-update-document-slide call the slide editor makes.

/** Creates a lecture (chapter) in a module for the given batches. Returns its id. */
export const createBoardLecture = async (input: {
    subjectId: string;
    moduleId: string;
    packageSessionIds: readonly string[];
    name: string;
}): Promise<string> => {
    const id = crypto.randomUUID();
    const response = await authenticatedAxiosInstance.post(
        ADD_CHAPTER,
        {
            id,
            chapter_name: input.name,
            status: 'ACTIVE',
            file_id: null,
            description: '',
            // null: the server appends the lecture after the others.
            chapter_order: null,
        },
        {
            params: {
                subjectId: input.subjectId,
                moduleId: input.moduleId,
                commaSeparatedPackageSessionIds: input.packageSessionIds.join(','),
            },
        }
    );
    const data = response.data as { id?: string } | string | null;
    if (typeof data === 'string' && data) return data;
    return (data && typeof data === 'object' && data.id) || id;
};

/** Uploads the whiteboard file the way the slide editor does. Returns the file id. */
export const uploadPresentationFile = async (
    slideId: string,
    file: unknown,
    instituteId: string
): Promise<string> => {
    const token = getTokenDecodedData(getTokenFromCookie(TokenKey.accessToken));
    const json = new File(
        [new Blob([JSON.stringify(file)], { type: 'application/json' })],
        `excalidraw_${slideId}_${Date.now()}.json`,
        { type: 'application/json' }
    );
    const fileId = await UploadFileInS3(
        json,
        () => undefined,
        token?.sub || '',
        instituteId,
        'ADMIN',
        true
    );
    if (!fileId) throw new Error('upload failed');
    return fileId;
};

export const addPresentationSlide = async (
    place: {
        chapterId: string;
        moduleId: string;
        subjectId: string;
        packageSessionId: string;
        instituteId: string;
    },
    payload: PresentationSlidePayload
): Promise<void> => {
    await authenticatedAxiosInstance.post(ADD_UPDATE_DOCUMENT_SLIDE, payload, { params: place });
};

// ---- Add to a lecture ---------------------------------------------------------
// A slide that is on the board (or in the drawer) copied into a lecture of the
// board's batch: the platform's own copy-slide call, the one the slides menu's
// "Copy to" makes. Rejects with the server's answer (a restricted teacher
// writing into a shared lecture gets a 403 with the reason).

export interface SlidePlace {
    chapterId: string;
    moduleId: string;
    subjectId: string;
    packageSessionId: string;
}

export const copySlideToLecture = async (
    slideId: string,
    from: SlidePlace,
    to: SlidePlace
): Promise<void> => {
    await authenticatedAxiosInstance.post(COPY_SLIDE, null, {
        params: {
            slideId,
            oldChapterId: from.chapterId,
            oldModuleId: from.moduleId,
            oldSubjectId: from.subjectId,
            oldPackageSessionId: from.packageSessionId,
            newChapterId: to.chapterId,
            newModuleId: to.moduleId,
            newSubjectId: to.subjectId,
            newPackageSessionId: to.packageSessionId,
            // No status / position: the institute's "copied slide" setting
            // decides draft or published, and the copy goes to the end.
        },
    });
};
