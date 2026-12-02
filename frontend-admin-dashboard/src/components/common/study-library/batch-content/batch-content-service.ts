import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BATCH_CONTENT } from '@/constants/urls';
import { getInstituteId } from '@/constants/helper';

export interface BatchSharingInfo {
    package_session_id: string;
    shared_subjects: number;
    shared_chapters: number;
    /** Other batches sharing at least one subject or chapter with this batch. */
    other_batches: number;
    /** Only when a chapter was asked about: batches linked to it, this one included. */
    chapter_batches: number | null;
    chapter_other_batch_names: string[] | null;
}

export interface BatchCopyResult {
    package_session_id: string;
    subjects_copied: number;
    modules_copied: number;
    chapters_copied: number;
    chapters_moved: number;
    slides_copied: number;
    learners_with_progress_copied: number;
    /** original chapter id -> this batch's copy */
    chapter_ids: Record<string, string>;
    /** original slide id -> this batch's copy */
    slide_ids: Record<string, string>;
}

export const batchSharingQueryKey = (packageSessionId: string, chapterId?: string) => [
    'BATCH_CONTENT_SHARING',
    packageSessionId,
    chapterId ?? null,
];

export const useBatchSharing = (packageSessionId: string, chapterId?: string, enabled = true) =>
    useQuery({
        queryKey: batchSharingQueryKey(packageSessionId, chapterId),
        queryFn: async () => {
            const response = await authenticatedAxiosInstance.get<BatchSharingInfo>(
                `${BATCH_CONTENT}/sharing`,
                {
                    params: {
                        instituteId: getInstituteId(),
                        packageSessionId,
                        ...(chapterId ? { chapterId } : {}),
                    },
                }
            );
            return response.data;
        },
        enabled: enabled && !!packageSessionId,
        staleTime: 60 * 1000,
    });

/** Chapter copy-on-write for one batch. */
export const useMakeChapterOwn = () => {
    const queryClient = useQueryClient();
    return useMutation({
        mutationFn: async (args: { packageSessionId: string; chapterId: string }) => {
            const response = await authenticatedAxiosInstance.post<BatchCopyResult>(
                `${BATCH_CONTENT}/make-chapter-own`,
                null,
                {
                    params: {
                        instituteId: getInstituteId(),
                        packageSessionId: args.packageSessionId,
                        chapterId: args.chapterId,
                    },
                }
            );
            return response.data;
        },
        onSuccess: () => invalidateContent(queryClient),
    });
};

/** Every shared subject / module / chapter of this batch becomes its own copy. */
export const useMakeBatchOwn = () => {
    const queryClient = useQueryClient();
    return useMutation({
        mutationFn: async (args: { packageSessionId: string }) => {
            const response = await authenticatedAxiosInstance.post<BatchCopyResult>(
                `${BATCH_CONTENT}/make-batch-own`,
                null,
                {
                    params: {
                        instituteId: getInstituteId(),
                        packageSessionId: args.packageSessionId,
                    },
                }
            );
            return response.data;
        },
        onSuccess: () => invalidateContent(queryClient),
    });
};

const invalidateContent = (queryClient: ReturnType<typeof useQueryClient>) => {
    queryClient.invalidateQueries({ queryKey: ['BATCH_CONTENT_SHARING'] });
    queryClient.invalidateQueries({ queryKey: ['GET_INIT_STUDY_LIBRARY'] });
    queryClient.invalidateQueries({ queryKey: ['GET_MODULES_WITH_CHAPTERS'] });
    queryClient.invalidateQueries({ queryKey: ['slides'] });
    queryClient.invalidateQueries({ queryKey: ['GET_SLIDES_COUNT'] });
};
