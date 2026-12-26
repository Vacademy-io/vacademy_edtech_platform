/**
 * "Join this course to continue": shown when the server refuses a lesson because the learner
 * has no live place in that course (see use-content-refusal-store). The course page handles
 * refusals for a batch inline (it switches to the not-joined view), so the dialog stays away there.
 */

import { useTranslation } from "react-i18next";
import { useNavigate, useRouterState } from "@tanstack/react-router";
import { MyDialog } from "@/components/design-system/dialog";
import { MyButton } from "@/components/design-system/button";
import { useContentRefusalStore } from "@/stores/content-access/use-content-refusal-store";
import { getTerminology } from "@/components/common/layout-container/sidebar/utils";
import { ContentTerms, SystemTerms } from "@/types/naming-settings";

const COURSE_PAGE = "/study-library/courses/course-details";

export const NotEnrolledDialog = () => {
  const { t } = useTranslation("layoutCommonB");
  const refusal = useContentRefusalStore((s) => s.refusal);
  const dismiss = useContentRefusalStore((s) => s.dismiss);
  const navigate = useNavigate();
  const pathname = useRouterState({ select: (s) => s.location.pathname });
  const courseId: unknown = useRouterState({
    select: (s) => (s.location.search as { courseId?: unknown })?.courseId,
  });

  // The course page switches to its not-joined view for a refused batch; a
  // refusal that names only a chapter is explained here wherever it happens.
  const onCoursePage = pathname.replace(/\/+$/, "") === COURSE_PAGE;
  if (!refusal || (onCoursePage && refusal.packageSessionId)) return null;

  const course = getTerminology(ContentTerms.Course, SystemTerms.Course);
  const hasCourse = typeof courseId === "string" && courseId.length > 0;

  const goToCourse = () => {
    dismiss();
    if (hasCourse) {
      navigate({ to: COURSE_PAGE, search: { courseId: courseId as string, selectedTab: "ALL" } });
    } else {
      navigate({ to: "/study-library/courses" });
    }
  };

  return (
    <MyDialog
      open
      onOpenChange={(open) => {
        if (!open) dismiss();
      }}
      heading={t("contentAccess.notEnrolled.heading", { course })}
      dialogWidth="w-96"
    >
      <div className="flex flex-col gap-4 p-2">
        <p className="text-body text-neutral-600">
          {t("contentAccess.notEnrolled.body", { course })}
        </p>
        <MyButton buttonType="primary" onClick={goToCourse}>
          {hasCourse
            ? t("contentAccess.notEnrolled.seeCourse", { course })
            : t("contentAccess.notEnrolled.seeCourses", { course })}
        </MyButton>
      </div>
    </MyDialog>
  );
};
