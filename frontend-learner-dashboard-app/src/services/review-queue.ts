import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import { LEARNER_REVIEW } from "@/constants/urls";
import { getInstituteId } from "@/constants/helper";
import { getStudentDisplaySettings } from "@/services/student-display-settings";
import { useContentStore } from "@/stores/study-library/chapter-sidebar-store";
import { useLessonNotesStore } from "@/stores/study-library/lesson-notes-store";
import { useModulesWithChaptersStore } from "@/stores/study-library/use-modules-with-chapters-store";
import { getChapterName } from "@/utils/study-library/get-name-by-id/getChapterById";

/**
 * The learner's review queue: questions they answered and flashcards they are
 * still learning come back on a widening schedule (1, 3, 7, 16, 35 days), and
 * the same answers show how well they know each chapter. Private to the learner.
 */

export interface ReviewCard {
  id: string;
  course_id?: string | null;
  package_session_id?: string | null;
  chapter_id?: string | null;
  chapter_name?: string | null;
  course_name?: string | null;
  slide_id: string;
  slide_title?: string | null;
  kind: "MCQ" | "FLASHCARD";
  front: string;
  back?: string | null;
  options?: string[] | null;
  correct_index?: number | null;
  review_stage: number;
  next_review_at?: string | null;
  times_correct: number;
  times_wrong: number;
}

export interface ChapterMastery {
  chapter_id: string;
  chapter_name?: string | null;
  cards: number;
  due: number;
  mastery: number;
  accuracy: number;
  level: "STRONG" | "GROWING" | "REVISE";
}

/** One answered question or rated flashcard, as a slide reports it. */
export interface ReviewItem {
  key: string;
  kind: "MCQ" | "FLASHCARD";
  front: string;
  back?: string;
  options?: string[];
  correct_index?: number;
  answered_correct: boolean;
}

let enabledCache: Promise<boolean> | null = null;
/** The institute's switch (Student Display Settings reviewQueue.enabled, default on). */
export const reviewQueueEnabled = (): Promise<boolean> => {
  if (!enabledCache) {
    enabledCache = getStudentDisplaySettings(false)
      .then((s) => s?.reviewQueue?.enabled !== false)
      .catch(() => true);
  }
  return enabledCache;
};

export async function fetchDueCards(instituteId: string, courseId?: string, limit = 20): Promise<ReviewCard[]> {
  const { data } = await authenticatedAxiosInstance.get<ReviewCard[]>(`${LEARNER_REVIEW}/due`, {
    params: { institute_id: instituteId, course_id: courseId || undefined, limit },
  });
  return Array.isArray(data) ? data : [];
}

export async function fetchDueCardCount(instituteId: string, courseId?: string): Promise<number> {
  const { data } = await authenticatedAxiosInstance.get<{ due: number }>(`${LEARNER_REVIEW}/count`, {
    params: { institute_id: instituteId, course_id: courseId || undefined },
  });
  return typeof data?.due === "number" ? data.due : 0;
}

export async function recordCardReview(id: string, remembered: boolean): Promise<ReviewCard> {
  const { data } = await authenticatedAxiosInstance.post<ReviewCard>(`${LEARNER_REVIEW}/cards/${id}/review`, {
    remembered,
  });
  return data;
}

export async function fetchChapterMastery(courseId: string): Promise<ChapterMastery[]> {
  const { data } = await authenticatedAxiosInstance.get<ChapterMastery[]>(`${LEARNER_REVIEW}/mastery`, {
    params: { course_id: courseId },
  });
  return Array.isArray(data) ? data : [];
}

const clip = (v: unknown, max: number) => (typeof v === "string" ? v.slice(0, max) : undefined);

/** Keeps only well-formed items (a slide's message is untrusted input). */
export const cleanReviewItems = (raw: unknown): ReviewItem[] => {
  if (!Array.isArray(raw)) return [];
  const out: ReviewItem[] = [];
  for (const r of raw.slice(0, 60)) {
    if (!r || typeof r !== "object") continue;
    const o = r as Record<string, unknown>;
    const kind = o.kind === "MCQ" || o.kind === "FLASHCARD" ? o.kind : null;
    const key = clip(o.key, 255);
    const front = clip(o.front, 4000);
    if (!kind || !key || !front?.trim()) continue;
    const options = Array.isArray(o.options)
      ? o.options.filter((x): x is string => typeof x === "string").slice(0, 8).map((x) => x.slice(0, 1000))
      : undefined;
    const idx = typeof o.correct_index === "number" ? o.correct_index : undefined;
    if (kind === "MCQ" && (!options || options.length < 2 || idx === undefined || idx < 0 || idx >= options.length)) continue;
    const back = clip(o.back, 6000);
    if (kind === "FLASHCARD" && !back?.trim()) continue;
    out.push({ key, kind, front, back, options, correct_index: idx, answered_correct: o.answered_correct === true });
  }
  return out;
};

/**
 * Sends answered questions from the slide on screen to the review queue, with the
 * slide's course and chapter read from the player's stores. Quietly does nothing
 * outside the player, for a signed-out visitor, or when the institute switched it off.
 */
export async function addReviewItemsFromActiveSlide(items: ReviewItem[], slideIdHint?: string): Promise<void> {
  if (!items.length) return;
  try {
    // Only the course player knows which course and chapter a slide belongs to.
    if (!window.location.pathname.includes("/slides")) return;
    if (!(await reviewQueueEnabled())) return;
    const { activeItem, currentPackageSessionId } = useContentStore.getState();
    const slideId = slideIdHint || activeItem?.id;
    if (!slideId) return;
    const instituteId = await getInstituteId();
    if (!instituteId) return;
    const search = new URLSearchParams(window.location.search);
    const chapterId = search.get("chapterId") || undefined;
    const modules = useModulesWithChaptersStore.getState().modulesWithChaptersData;
    const chapterName = chapterId ? getChapterName(chapterId, modules) : null;
    const courseName = useLessonNotesStore.getState().courseName;
    for (let i = 0; i < items.length; i += 60) {
      await authenticatedAxiosInstance.post(`${LEARNER_REVIEW}/cards`, {
        institute_id: instituteId,
        course_id: search.get("courseId") || undefined,
        package_session_id: currentPackageSessionId || search.get("sessionId") || undefined,
        chapter_id: chapterId,
        chapter_name: chapterName?.slice(0, 500) || undefined,
        course_name: courseName?.trim().slice(0, 500) || undefined,
        slide_id: slideId,
        slide_title: activeItem?.id === slideId ? activeItem?.title?.slice(0, 500) : undefined,
        cards: items.slice(i, i + 60),
      });
    }
  } catch {
    /* The queue is a bonus: a failed send never interrupts the lesson. */
  }
}
