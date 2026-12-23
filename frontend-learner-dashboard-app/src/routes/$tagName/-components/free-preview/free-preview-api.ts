import axios from "axios";
import { useQuery } from "@tanstack/react-query";
import { BASE_URL } from "@/constants/urls";

/**
 * Free lessons: the ones an institute opens to visitors before they enrol
 * (admin: course → Outline → Free preview). Lists carry titles and lengths
 * only; a lesson's content comes from /lesson, and only while it is free.
 */

const OPEN = `${BASE_URL}/admin-core-service/open/v1/free-preview`;

// Visitors have no session, and a stale token must not decide what they see.
const http = axios.create({ withCredentials: false });

export type FreeLessonKind = "VIDEO" | "AUDIO" | "SCORM" | "PDF" | "DOC" | "HTML";

export interface FreeLesson {
  slide_id: string;
  title: string;
  kind: FreeLessonKind;
  chapter_name?: string;
  duration_millis?: number;
  total_pages?: number;
  /** Minutes of a video or pages of a PDF open to visitors; absent: all of it. */
  limit_value?: number;
}

export interface CourseFreeLessons {
  course_id: string;
  course_name?: string;
  image_file_id?: string;
  lessons: FreeLesson[];
}

export interface FreeLessonContent {
  lesson: FreeLesson;
  video_url?: string;
  document_url?: string;
  audio_url?: string;
  /** A SCORM lesson's player address. */
  scorm_url?: string;
  html?: string;
  /** Locked lessons that follow in the same chapter. `kind` is absent for tests, assignments… */
  next: Array<{ title: string; kind?: FreeLessonKind }>;
}

const list = (v: unknown): FreeLesson[] => (Array.isArray(v) ? (v as FreeLesson[]).filter((l) => l?.slide_id) : []);

/** The course's free lessons. Empty while loading, on an error, and for a course that has none. */
export const useCourseFreeLessons = (courseId?: string): FreeLesson[] => {
  const { data } = useQuery({
    queryKey: ["free-preview-course", courseId],
    queryFn: async () =>
      list((await http.get<CourseFreeLessons>(`${OPEN}/course`, { params: { courseId } })).data?.lessons),
    enabled: !!courseId,
    staleTime: 60_000,
    // An extra on the course page: without it the page is complete, so no second try.
    retry: false,
  });
  return data ?? NONE;
};
const NONE: FreeLesson[] = [];

export const useInstituteFreeLessons = (instituteId?: string) =>
  useQuery({
    queryKey: ["free-preview-institute", instituteId],
    queryFn: async () => {
      const { data } = await http.get<CourseFreeLessons[]>(`${OPEN}/institute`, { params: { instituteId } });
      return (Array.isArray(data) ? data : []).filter((c) => c?.course_id && list(c.lessons).length > 0);
    },
    enabled: !!instituteId,
    staleTime: 60_000,
    retry: 1,
  });

export const useFreeLessonContent = (courseId: string, slideId: string | null, enabled: boolean) =>
  useQuery({
    queryKey: ["free-preview-lesson", courseId, slideId],
    queryFn: async () =>
      (await http.get<FreeLessonContent>(`${OPEN}/lesson`, { params: { courseId, slideId } })).data,
    enabled: enabled && !!slideId,
    staleTime: 60_000,
    retry: 1,
  });

/** Saves the visitor as a lead. Returns the id of the list it went to. */
export const submitFreePreviewLead = async (lead: {
  instituteId: string;
  courseId: string;
  fullName: string;
  mobileNumber: string;
}): Promise<string> => {
  const { data } = await http.post<{ audience_id: string }>(`${OPEN}/lead`, {
    institute_id: lead.instituteId,
    course_id: lead.courseId,
    full_name: lead.fullName,
    mobile_number: lead.mobileNumber,
  });
  return data.audience_id;
};

/** Adds an opened lesson to the lead's profile (the same list as downloaded files). Never throws. */
export const recordLessonForLead = (entry: {
  instituteId: string;
  audienceId: string;
  mobileNumber: string;
  title: string;
  url: string;
}): void => {
  http
    .post(`${BASE_URL}/admin-core-service/open/v1/catalogue-resources/download`, {
      instituteId: entry.instituteId,
      audienceId: entry.audienceId,
      mobileNumber: entry.mobileNumber,
      resourceTitle: entry.title,
      resourceUrl: entry.url,
      pageRoute: FREE_LESSONS_ROUTE,
    })
    .catch(() => {
      /* the lesson still opens */
    });
};

/** The built-in page that lists every free lesson of the site. */
export const FREE_LESSONS_ROUTE = "free-lessons";
