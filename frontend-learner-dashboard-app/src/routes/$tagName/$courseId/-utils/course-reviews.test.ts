// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { clampStars, initialsOf, toReview, toSummary } from "./course-reviews";

describe("course reviews", () => {
  it("reads the summary and keeps the percentages in range", () => {
    const s = toSummary({ average_rating: 4.666, total_reviews: 3, percent_five_star: 66.67, percent_four_star: 33.33, percent_three_star: null, percent_two_star: 120, percent_one_star: -5 });
    expect(s.average).toBe(4.7);
    expect(s.count).toBe(3);
    expect(s.percents).toEqual([66.67, 33.33, 0, 100, 0]);
  });
  it("is empty (average 0) when there is no feedback", () => {
    expect(toSummary({ average_rating: null, total_reviews: 0 })).toMatchObject({ average: 0, count: 0 });
    expect(toSummary(undefined).count).toBe(0);
  });
  it("shows the full name only, never the username or email", () => {
    const r = toReview({ id: "r1", points: 4.4, text: "  Great  ", user: { full_name: "Neha Iyer", username: "9999999999", email: "n@x.test" }, created_at: "2026-12-08T10:00:00Z" });
    expect(r).toEqual({ id: "r1", rating: 4, text: "Great", name: "Neha Iyer", createdAt: "2026-12-08T10:00:00Z" });
    expect(toReview({ id: "r2", points: 5, text: "x", user: { username: "9999999999" } }).name).toBe("");
  });
  it("clamps stars to 0-5 and makes initials", () => {
    expect(clampStars(9)).toBe(5);
    expect(clampStars("x")).toBe(0);
    expect(initialsOf("Riya Sharma")).toBe("RS");
    expect(initialsOf("Aman")).toBe("AM");
    expect(initialsOf("")).toBe("?");
  });
});
