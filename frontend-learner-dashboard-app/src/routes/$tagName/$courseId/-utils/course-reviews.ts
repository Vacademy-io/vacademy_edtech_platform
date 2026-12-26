import axios from "axios";
import { GET_PACKAGE_RATINGS, GET_PACKAGE_RATING_SUMMARY } from "@/constants/urls";

/**
 * Approved student feedback for the store's course page. The backend only
 * returns ACTIVE ratings here (an admin approves them in the course's
 * Ratings & Reviews), so pending, declined and deleted feedback never arrives.
 */

const publicAxios = axios.create({ withCredentials: false });

export interface CourseReview {
  id: string;
  /** 1–5. */
  rating: number;
  text: string;
  /** Full name only: the username can be an email address or a phone number. */
  name: string;
  createdAt: string | null;
}

export interface CourseReviewSummary {
  /** One decimal, 0 when there is no feedback. */
  average: number;
  count: number;
  /** Share of reviews per star, index 0 = 5 stars … index 4 = 1 star (0–100). */
  percents: [number, number, number, number, number];
}

export interface CourseReviews {
  summary: CourseReviewSummary;
  reviews: CourseReview[];
}

const num = (v: unknown): number => {
  const n = Number(v);
  return Number.isFinite(n) ? n : 0;
};

export const clampStars = (v: unknown): number => Math.min(5, Math.max(0, Math.round(num(v))));

export const toSummary = (raw: any): CourseReviewSummary => {
  const count = Math.max(0, Math.round(num(raw?.total_reviews)));
  return {
    average: count ? Math.round(num(raw?.average_rating) * 10) / 10 : 0,
    count,
    percents: [
      num(raw?.percent_five_star),
      num(raw?.percent_four_star),
      num(raw?.percent_three_star),
      num(raw?.percent_two_star),
      num(raw?.percent_one_star),
    ].map((p) => Math.min(100, Math.max(0, p))) as CourseReviewSummary["percents"],
  };
};

export const toReview = (raw: any): CourseReview => ({
  id: String(raw?.id ?? ""),
  rating: clampStars(raw?.points),
  text: typeof raw?.text === "string" ? raw.text.trim() : "",
  name: (typeof raw?.user?.full_name === "string" && raw.user.full_name.trim()) || "",
  createdAt: typeof raw?.created_at === "string" ? raw.created_at : null,
});

/** The initials in the avatar circle; "?" for a reviewer with no name. */
export const initialsOf = (name: string): string => {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  const letters = parts.length >= 2 ? `${parts[0][0]}${parts[1][0]}` : (parts[0] ?? "").slice(0, 2);
  return letters.toUpperCase() || "?";
};

export async function fetchCourseReviews(courseId: string, size = 20): Promise<CourseReviews> {
  const [summaryRes, listRes] = await Promise.all([
    publicAxios.get(GET_PACKAGE_RATING_SUMMARY, { params: { sourceType: "PACKAGE", sourceId: courseId } }),
    publicAxios.post(
      GET_PACKAGE_RATINGS,
      { source_id: courseId, source_type: "PACKAGE" },
      { params: { pageNo: 0, pageSize: size } },
    ),
  ]);
  const content: unknown[] = Array.isArray(listRes.data?.content) ? listRes.data.content : [];
  return {
    summary: toSummary(summaryRes.data),
    // Stars with no words still count in the average but make an empty card.
    reviews: content
      .map(toReview)
      .filter((r) => r.rating > 0 && r.text)
      // The endpoint's own order is not guaranteed (a sort column on its native query is not safe to send).
      .sort((a, b) => Date.parse(b.createdAt ?? "") - Date.parse(a.createdAt ?? "") || 0),
  };
}
