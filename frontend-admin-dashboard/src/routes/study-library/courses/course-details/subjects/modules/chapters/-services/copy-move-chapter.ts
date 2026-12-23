import { COPY_CHAPTER, MOVE_CHAPTER } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import type { ModulesWithChapters } from '@/stores/study-library/use-modules-with-chapters-store';
import { useMutation, useQueryClient } from '@tanstack/react-query';

export const useCopyChapter = () => {
    const queryClient = useQueryClient();

    return useMutation({
        mutationFn: async ({
            packageSessionId,
            moduleId,
            chapterId,
            independent = false,
        }: {
            packageSessionId: string;
            moduleId: string;
            chapterId: string;
            /** true: new chapter + slide rows that can be edited on their own. false: linked to the original. */
            independent?: boolean;
        }) => {
            try {
                const response = await authenticatedAxiosInstance.post(
                    `${COPY_CHAPTER}?packageSessionId=${packageSessionId}&moduleId=${moduleId}&chapterId=${chapterId}&independent=${independent}`
                );
                return response.data;
            } catch (error) {
                throw new Error('Failed to copy chapter');
            }
        },
        onSuccess: () => {
            queryClient.invalidateQueries({ queryKey: ['GET_INIT_STUDY_LIBRARY'] });
            queryClient.invalidateQueries({ queryKey: ['GET_MODULES_WITH_CHAPTERS'] });
            queryClient.invalidateQueries({ queryKey: ['GET_STUDENT_SUBJECTS_PROGRESS'] });
        },
    });
};

/** What a chapter move names; the server requires every one of them. */
export interface MoveChapterRequest {
    /** The batch, subject and module the chapter is in now. */
    existingPackageSessionId: string;
    oldSubjectId: string;
    oldModuleId: string;
    /** The batch, subject and module it goes to. */
    newPackageSessionId: string;
    subjectId: string;
    moduleId: string;
    chapterId: string;
}

/** The address of a chapter move. Throws when one of the values is not known. */
export const moveChapterUrl = ({
    existingPackageSessionId,
    newPackageSessionId,
    oldModuleId,
    oldSubjectId,
    moduleId,
    chapterId,
    subjectId,
}: MoveChapterRequest): string => {
    const params = {
        existingPackageSessionId,
        newPackageSessionId,
        oldModuleId,
        oldSubjectId,
        moduleId,
        chapterId,
        subjectId,
    };
    const unknown = Object.entries(params)
        .filter(([, value]) => !value)
        .map(([name]) => name);
    if (unknown.length > 0) {
        throw new Error(`A chapter move needs ${unknown.join(', ')}`);
    }
    return `${MOVE_CHAPTER}?${new URLSearchParams(params).toString()}`;
};

/** The module that lists the chapter, when exactly one of the given modules does. */
export const moduleListingChapter = (
    modules: ModulesWithChapters[] | null | undefined,
    chapterId: string
): string | undefined => {
    const listing = (modules ?? []).filter(({ chapters }) =>
        chapters.some(({ chapter }) => chapter.id === chapterId)
    );
    return listing.length === 1 ? listing[0]?.module.id : undefined;
};

export const useMoveChapter = () => {
    const queryClient = useQueryClient();

    return useMutation({
        mutationFn: async (request: MoveChapterRequest) => {
            try {
                const response = await authenticatedAxiosInstance.post(moveChapterUrl(request));
                return response.data;
            } catch (error) {
                throw new Error('Failed to move chapter');
            }
        },
        onSuccess: () => {
            queryClient.invalidateQueries({ queryKey: ['GET_INIT_STUDY_LIBRARY'] });
            queryClient.invalidateQueries({ queryKey: ['GET_MODULES_WITH_CHAPTERS'] });
        },
    });
};
