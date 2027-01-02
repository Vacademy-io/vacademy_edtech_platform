import { useQuery } from "@tanstack/react-query";
import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import { GET_QUIZ_SLIDE_ACTIVITY_LOGS } from "@/constants/urls";

export interface QuizSideEntry {
  id: string;
  question_id: string;
  response_json: string | null;
  response_status: string | null;
  instructor_feedback?: string | null;
  instructor_feedback_file_id?: string | null;
}

export interface QuizAttemptLog {
  id: string;
  start_time: string | null;
  end_time: string | null;
  /** What the server actually sends (ActivityLogDTO is snake_case: *_in_millis). */
  start_time_in_millis?: number | null;
  end_time_in_millis?: number | null;
  percentage_watched: number | null;
  status: string | null;
  quiz_sides?: QuizSideEntry[];
}

interface PageResponse {
  content: QuizAttemptLog[];
  totalElements: number;
  totalPages: number;
  number: number;
}

const millisToIso = (ms: number | null | undefined): string | null =>
  typeof ms === "number" && Number.isFinite(ms) ? new Date(ms).toISOString() : null;

/**
 * The server sends `start_time_in_millis` / `end_time_in_millis` and no ORDER BY, but the
 * quiz review picks "the latest attempt" from `end_time` / `start_time`. Without them every
 * attempt had time 0, nothing was sorted, and the review showed whichever old attempt the
 * database returned first (right answers shown wrong, answered questions shown skipped).
 * Fills the two timestamps in and returns the attempts newest first.
 */
export const normalizeQuizAttemptLogs = (logs: QuizAttemptLog[]): QuizAttemptLog[] => {
  const withTimes = logs.map((l) => ({
    ...l,
    start_time: l.start_time ?? millisToIso(l.start_time_in_millis),
    end_time: l.end_time ?? millisToIso(l.end_time_in_millis),
  }));
  const at = (l: QuizAttemptLog) => {
    const t = new Date(l.end_time ?? l.start_time ?? 0).getTime();
    return Number.isNaN(t) ? 0 : t;
  };
  return withTimes.sort((a, b) => at(b) - at(a));
};

export const useGetQuizSlideActivityLogs = (userId: string | undefined, slideId: string | undefined) => {
  return useQuery<QuizAttemptLog[]>({
    queryKey: ["quiz-slide-activity-logs", userId, slideId],
    queryFn: async () => {
      const response = await authenticatedAxiosInstance.get<PageResponse>(
        `${GET_QUIZ_SLIDE_ACTIVITY_LOGS}?userId=${userId}&slideId=${slideId}&pageNo=0&pageSize=50`
      );
      return normalizeQuizAttemptLogs(response.data.content ?? []);
    },
    enabled: !!userId && !!slideId,
    staleTime: 30_000,
  });
};
