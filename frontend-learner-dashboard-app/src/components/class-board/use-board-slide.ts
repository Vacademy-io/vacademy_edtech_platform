import { useQuery } from "@tanstack/react-query";
import { fetchSlidesByChapterId, type Slide } from "@/hooks/study-library/use-slides";

/**
 * The slide behind a placed item whose content is not kept in the board (a
 * page, a question, a quiz). Read with the same slides call the lesson screen
 * makes, so the server decides what this learner may see: an unpublished
 * slide, or one from a course they are not in, simply is not there — and the
 * item shows the quiet "not available" card.
 */
export interface BoardSlideResult {
  slide: Slide | null;
  loading: boolean;
  /** The call failed, or the slide is not among what this learner gets. */
  missing: boolean;
}

export function useBoardSlide(ref: { slide_id: string; chapter_id: string | null }): BoardSlideResult {
  const chapterId = ref.chapter_id ?? "";
  const query = useQuery({
    // Its own key: the lesson screen's cache also drives offline copies and tracking.
    queryKey: ["class-board-slides", chapterId],
    queryFn: async (): Promise<Slide[]> => {
      const data = await fetchSlidesByChapterId(chapterId);
      return Array.isArray(data) ? data : [];
    },
    enabled: !!chapterId && !!ref.slide_id,
    retry: false,
    refetchOnWindowFocus: false,
    staleTime: 5 * 60 * 1000,
  });
  const slide = (query.data || []).find((item) => item?.id === ref.slide_id) ?? null;
  return {
    slide,
    loading: !!chapterId && query.isLoading,
    // No chapter: nothing the learner app can ask for.
    missing: !chapterId || query.isError || (query.isSuccess && !slide),
  };
}
