import { useEffect, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import { getCurrentUserId } from "@/lib/auth/sessionUtility";
import { getInstituteId } from "@/constants/helper";
import { BASE_URL } from "@/constants/urls";
import { currentInstituteId } from "@/services/survey";

/**
 * A learner's year, worked out once outside the app and only read here. Shapes mirror the
 * backend's snake_case JSON (admin_core_service features/year_review).
 */
export interface YearStoryData {
  /** "short" for a learner who only took a first step. */
  kind: "full" | "short";
  /** Absent when the record has no name fit to be greeted with. */
  first_name?: string | null;
  /**
   * Picks the words: "dance" for a dance school; "app" for a school whose classes are held
   * outside the app, which saw only part of the studying. Others studied.
   */
  activity?: "dance" | "app" | null;
  days: number;
  /** Active days in each month, January first. */
  months: number[];
  /** First active day, "2026-05-18"; for a short story, the day of its first step. */
  first_day?: string | null;
  /** Month (1-12) the institute's records begin, when that is after January. */
  records_from_month?: number | null;
  classes?: number | null;
  lessons?: number | null;
  tests?: number | null;
  /** Longest run of weeks with an active day. */
  weeks?: number | null;
  /** Favourite day of the week, 0 = Sunday. Absent when two days tie. */
  weekday?: number | null;
  /** Busiest hour, 0-23. Absent when two hours tie. */
  hour?: number | null;
  /** Shown as "years with us" instead of the counts, when it is two years or more. */
  member_since?: string | null;
  teacher?: string | null;
  first_step?: { type: "test" | "class" | "lesson"; name?: string | null } | null;
}

/** The institute's own look. Colours come as a set whose text is readable on its background. */
export interface YearStoryTheme {
  name: string;
  logo_file_id?: string | null;
  /** The logo is a picture of its own: no white tile behind it. */
  logo_bare?: boolean | null;
  /** The logo has no name in it, so the name is written next to it. */
  show_name?: boolean | null;
  bg: string;
  fg: string;
  alt: string;
  alt_fg: string;
  dot: string;
  btn_fg: string;
  /** A Google Fonts family. */
  font?: string | null;
}

export interface YearReview {
  available: boolean;
  year: number;
  story: YearStoryData;
  theme: YearStoryTheme;
  /** The institute's own last words; absent when it wrote none. */
  closing_message?: string | null;
}

const MINE = `${BASE_URL}/admin-core-service/year-review/v1/learner/mine`;

/** After this day no institute shows its 2026 stories, so no home page asks for one. */
const LAST_DAY = new Date(2027, 1, 1);

type Learner = { userId: string; instituteId: string };
let lastLearner: Learner | null | undefined;

/**
 * Whose year it is: undefined until the session has been read, null when it names nobody.
 * `remembered` starts from the last answer, so that the bar does not jump in on every page.
 */
function useLearner(remembered: boolean) {
  const [learner, setLearner] = useState(remembered ? lastLearner : undefined);
  useEffect(() => {
    let current = true;
    Promise.all([getCurrentUserId(), getInstituteId()])
      .then(([userId, instituteId]) => {
        lastLearner = userId && instituteId ? { userId, instituteId } : null;
        if (current) setLearner(lastLearner);
      })
      .catch(() => current && setLearner(null));
    return () => {
      current = false;
    };
  }, []);
  return learner;
}

/** The signed-in learner's story; none when there is nothing to show. */
export function useYearReview({ remembered = false } = {}) {
  const learner = useLearner(remembered);
  const { data, isLoading, isError, refetch } = useQuery({
    // Families share a phone: the next one to sign in must not find this one's story.
    queryKey: ["year-review", learner?.userId, learner?.instituteId],
    enabled: Boolean(learner) && new Date() < LAST_DAY,
    queryFn: async (): Promise<YearReview | null> => {
      const { data } = await authenticatedAxiosInstance.get<YearReview>(MINE, {
        params: { instituteId: learner?.instituteId },
      });
      return data?.available ? data : null;
    },
    staleTime: 30 * 60_000,
    retry: false,
    // The bar sits on every page: a failed request is not repeated by each one that opens.
    retryOnMount: false,
    refetchOnWindowFocus: false,
  });
  const owner = `${learner?.userId}:${learner?.instituteId}`;
  return { review: data, owner, isLoading: learner === undefined || isLoading, isError, refetch };
}

export async function markYearReviewOpened(): Promise<void> {
  const instituteId = await currentInstituteId();
  await authenticatedAxiosInstance.post(`${MINE}/opened`, null, { params: { instituteId } });
}
