import { isAxiosError } from 'axios';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { CLASS_BOARD_STAFF_BOARDS, classBoardSceneUrl, classBoardUrl } from '@/constants/urls';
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
