import { Suspense, lazy } from "react";
import { createFileRoute, useNavigate } from "@tanstack/react-router";

// The board viewer (and, on demand, the canvas library it draws with) loads
// only when a learner opens a board.
const ClassBoardScreen = lazy(() => import("@/components/class-board/class-board-screen"));

interface ClassBoardSearch {
  boardId?: string;
  packageSessionId?: string;
  courseId?: string;
  selectedTab?: string;
}

const asText = (value: unknown): string | undefined =>
  typeof value === "string" && value.trim() !== "" ? value : undefined;

export const Route = createFileRoute("/study-library/class-board/")({
  component: ClassBoardPage,
  validateSearch: (search: Record<string, unknown>): ClassBoardSearch => ({
    boardId: asText(search.boardId),
    packageSessionId: asText(search.packageSessionId),
    courseId: asText(search.courseId),
    selectedTab: asText(search.selectedTab),
  }),
});

function ClassBoardPage() {
  const { boardId, packageSessionId, courseId, selectedTab } = Route.useSearch();
  const navigate = useNavigate();
  // Back to the course the board was opened from; otherwise wherever the learner came from.
  const onBack = () => {
    if (courseId) {
      void navigate({
        to: "/study-library/courses/course-details",
        search: { courseId, packageSessionId, selectedTab } as never,
      });
    } else if (window.history.length > 1) {
      window.history.back();
    } else {
      void navigate({ to: "/study-library/courses" });
    }
  };
  return (
    <Suspense fallback={null}>
      <ClassBoardScreen boardId={boardId} onBack={onBack} />
    </Suspense>
  );
}
