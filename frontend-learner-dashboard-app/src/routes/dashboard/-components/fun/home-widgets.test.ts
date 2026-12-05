import { describe, expect, it } from "vitest";
import { DEFAULT_STUDENT_DISPLAY_SETTINGS } from "@/constants/display-settings/student-defaults";
import { FUN_DRAWS_OWN_CARD, funHomeKeeps } from "./home-widgets";

describe("funHomeKeeps", () => {
  it("keeps the widgets the Fun home draws in its own way", () => {
    for (const id of ["continueLearning", "enrolledCourses", "custom", "gettingStarted"]) {
      expect(funHomeKeeps(id)).toBe(true);
    }
  });

  it("draws four widgets as its own cards instead of the standard widget", () => {
    for (const id of ["todayTasks", "upcomingLiveClasses", "statsRow", "gamification"]) {
      expect(funHomeKeeps(id)).toBe(false);
    }
  });

  it("never hides a widget because of the theme: the rest show as the standard widget", () => {
    for (const id of [
      "learningAnalytics",
      "myMembership",
      "myBooks",
      "myOrders",
      "thisWeekAttendance",
      "myMentors",
      "getApp",
    ]) {
      expect(funHomeKeeps(id)).toBe(true);
    }
  });

  it("keeps the Explore Memberships / Explore Books buttons, as main does", () => {
    expect(funHomeKeeps("exploreMemberships")).toBe(true);
    expect(funHomeKeeps("exploreBooks")).toBe(true);
  });

  it("names only real widget ids (plus the stats row the page builds)", () => {
    const known = new Set<string>([
      ...DEFAULT_STUDENT_DISPLAY_SETTINGS.dashboard.widgets.map((w) => w.id),
      "statsRow",
    ]);
    for (const id of FUN_DRAWS_OWN_CARD) expect(known.has(id)).toBe(true);
  });
});
