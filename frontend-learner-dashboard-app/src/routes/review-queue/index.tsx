import { createFileRoute } from "@tanstack/react-router";
import { LayoutContainer } from "@/components/common/layout-container/layout-container";
import { ReviewQueuePage } from "@/components/review-queue/ReviewQueuePage";

type ReviewSearch = { courseId?: string };

export const Route = createFileRoute("/review-queue/")({
  validateSearch: (search: Record<string, unknown>): ReviewSearch => ({
    courseId: typeof search.courseId === "string" ? search.courseId : undefined,
  }),
  component: function ReviewQueueRoute() {
    const { courseId } = Route.useSearch();
    return (
      <LayoutContainer>
        <ReviewQueuePage courseId={courseId} />
      </LayoutContainer>
    );
  },
});
