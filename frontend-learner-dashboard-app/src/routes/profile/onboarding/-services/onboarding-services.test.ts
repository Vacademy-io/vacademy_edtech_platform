import { describe, expect, it, vi } from "vitest";

vi.mock("@/lib/auth/axiosInstance", () => ({ default: {} }));
vi.mock("@/constants/urls", () => ({ BASE_URL: "" }));

import {
  examWindow,
  getCurrentStepInfo,
  type OnboardingInstanceDTO,
  type OnboardingStepInstanceDTO,
} from "./onboarding-services";

const at = (type: string, canAct = true, status = "IN_PROGRESS") =>
  getCurrentStepInfo({
    status,
    current_step_id: null,
    step_instances: [
      { id: "s", step_type: type, status: "IN_PROGRESS", learner_can_act: canAct },
    ] as OnboardingStepInstanceDTO[],
  } as OnboardingInstanceDTO);

describe("getCurrentStepInfo", () => {
  it("never locks a current student out over an application", () => {
    const run = (extra: Partial<OnboardingInstanceDTO>) =>
      getCurrentStepInfo({
        status: "IN_PROGRESS",
        current_step_id: null,
        step_instances: [
          { id: "s", step_type: "DOCUMENTS", status: "IN_PROGRESS", learner_can_act: true },
        ] as OnboardingStepInstanceDTO[],
        ...extra,
      } as OnboardingInstanceDTO);
    const application = { number: 7, intake_name: "2027-28", courses: [] };
    expect(run({ application, already_enrolled: true })?.locksDashboard).toBe(false);
    expect(run({ application, already_enrolled: true })?.isActionable).toBe(true);
    // A new applicant has nothing else to see yet, and a new student's joining steps still come first.
    expect(run({ application, already_enrolled: false })?.locksDashboard).toBe(true);
    expect(run({ already_enrolled: true })?.locksDashboard).toBe(true);
  });

  it("locks the dashboard only for things to fill in or hand in", () => {
    for (const type of ["FORM", "DOCUMENTS"]) expect(at(type)?.locksDashboard).toBe(true);
    for (const type of ["PAYMENT", "EXAM", "INTERVIEW", "SELECTION"]) {
      expect(at(type)?.isActionable).toBe(true);
      expect(at(type)?.locksDashboard).toBe(false);
    }
  });

  it("never asks the learner to do a staff task", () => {
    for (const type of ["TASK", "ENROL"])
      expect(at(type)).toMatchObject({ isActionable: false, showsWhileWaiting: false });
  });

  it("keeps an exam being marked, a booked interview and an undecided place in view", () => {
    for (const type of ["EXAM", "INTERVIEW", "SELECTION"])
      expect(at(type, false)).toMatchObject({ isActionable: false, showsWhileWaiting: true });
  });

  it("has no current step once stopped", () => {
    expect(at("FORM", true, "CANCELLED")).toBeNull();
  });
});

describe("examWindow", () => {
  const now = new Date("2026-12-11T10:00:00Z");
  it("follows the opening hours", () => {
    expect(examWindow({ opens_at: null, closes_at: null }, now)).toBe("OPEN");
    expect(examWindow({ opens_at: "2026-12-12T00:00:00Z", closes_at: null }, now)).toBe("NOT_YET");
    expect(examWindow({ opens_at: null, closes_at: "2026-12-11T10:00:00Z" }, now)).toBe("CLOSED");
  });
});
