import { useCallback, useEffect, useState } from "react";
import { useNavigate } from "@tanstack/react-router";
import { getInstituteId } from "@/constants/helper";
import { fetchEnrolledCourses, type EnrolledCourse } from "@/services/enrolled-courses";
import { getStudentDisplaySettings } from "@/services/student-display-settings";
import LocalStorageUtils from "@/utils/localstorage";

/**
 * The learner's courses for the Coaching home's header. It asks for the same
 * page as the courses widget below it, so both share one request.
 */
export function useHomeCourses(enabled: boolean): { courses: EnrolledCourse[]; isLoading: boolean } {
  const [courses, setCourses] = useState<EnrolledCourse[]>([]);
  const [isLoading, setIsLoading] = useState(enabled);

  useEffect(() => {
    if (!enabled) {
      setIsLoading(false);
      return;
    }
    let alive = true;
    setIsLoading(true);
    (async () => {
      const instituteId = await getInstituteId();
      if (!instituteId) return;
      const settings = await getStudentDisplaySettings(false).catch(() => null);
      const all = settings?.allCourses?.showAllEnrolledOnDashboard === true;
      const ask = () => fetchEnrolledCourses(instituteId, undefined, { all });
      // The widget cancels the shared request when it leaves the page: ask once more.
      const rows = await ask().catch(() => (alive ? ask() : []));
      if (alive) setCourses(rows);
    })()
      // No list: the header shows the greeting on its own.
      .catch(() => undefined)
      .finally(() => {
        if (alive) setIsLoading(false);
      });
    return () => {
      alive = false;
    };
  }, [enabled]);

  return { courses, isLoading };
}

/** Opens a course's page, with the percent the list knows as its first value. */
export function useOpenCourse(): (course: EnrolledCourse) => void {
  const navigate = useNavigate();
  return useCallback(
    (course: EnrolledCourse) => {
      try {
        LocalStorageUtils.set(`COURSE_PCT_${course.id}`, { value: course.percentComplete, ts: Date.now() });
      } catch {
        // Storage full or private mode: the page asks for its own number.
      }
      navigate({
        to: "/study-library/courses/course-details",
        search: {
          courseId: course.id,
          packageSessionId: course.packageSessionId,
          selectedTab: course.state === "COMPLETED" ? "COMPLETED" : "PROGRESS",
          percentageCompleted: course.percentComplete,
        },
      });
    },
    [navigate],
  );
}
