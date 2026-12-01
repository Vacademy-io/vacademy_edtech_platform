import { useQuery } from '@tanstack/react-query';
import {
    fetchDirectSlides,
    fetchSlidesOnly,
} from '@/routes/study-library/courses/-services/getAllSlides';
import type { LibrarySlideLike } from '@/components/common/class-board/board-library';
import type { QuestionSlideLike } from '@/components/common/class-board/board-question';
import { useBoardBatchId } from './board-context';

/**
 * The slide behind a placed item whose content is not kept in the scene (a
 * page, a question, a quiz): read with the slides call the lecture screen
 * makes — one call per lecture, shared by every item from it.
 */
export type BoardSlide = LibrarySlideLike & QuestionSlideLike;

const STALE_MS = 5 * 60 * 1000;

export const boardSlidesQuery = (chapterId: string | null, packageSessionId: string) => ({
    queryKey: [
        'CLASS_BOARD_SLIDES',
        chapterId ? `chapter:${chapterId}` : `batch:${packageSessionId}`,
    ],
    queryFn: async (): Promise<BoardSlide[]> => {
        const data = chapterId
            ? await fetchSlidesOnly(chapterId)
            : await fetchDirectSlides(packageSessionId);
        return Array.isArray(data) ? (data as BoardSlide[]) : [];
    },
    staleTime: STALE_MS,
});

export interface BoardSlideResult {
    slide: BoardSlide | null;
    loading: boolean;
    /** The call failed, or the slide is no longer in its lecture. */
    failed: boolean;
}

export function useBoardSlide(ref: {
    slide_id: string;
    chapter_id: string | null;
    package_session_id?: string | null;
}): BoardSlideResult {
    const boardBatchId = useBoardBatchId();
    const packageSessionId = ref.package_session_id || boardBatchId;
    const query = useQuery({
        ...boardSlidesQuery(ref.chapter_id, packageSessionId),
        enabled: !!ref.slide_id && (!!ref.chapter_id || !!packageSessionId),
    });
    const slide =
        (query.data || []).find(
            (item) => item.id === ref.slide_id && (item.status || '').toUpperCase() !== 'DELETED'
        ) ?? null;
    return {
        slide,
        loading: query.isLoading,
        failed: query.isError || (query.isSuccess && !slide),
    };
}
