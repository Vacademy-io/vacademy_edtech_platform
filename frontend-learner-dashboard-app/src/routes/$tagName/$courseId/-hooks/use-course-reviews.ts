import { useQuery } from "@tanstack/react-query";
import { fetchCourseReviews, type CourseReviews } from "../-utils/course-reviews";

/**
 * The course's approved feedback. A failed or empty answer means "no
 * reviews": the course page then simply has no Reviews tab.
 */
export const useCourseReviews = (courseId: string | undefined) =>
  useQuery<CourseReviews | null>({
    queryKey: ["COURSE_STORE_REVIEWS", courseId],
    queryFn: () => fetchCourseReviews(courseId as string).catch(() => null),
    enabled: !!courseId,
    staleTime: 5 * 60 * 1000,
  });
