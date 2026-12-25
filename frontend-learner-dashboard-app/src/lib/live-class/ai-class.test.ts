import { describe, expect, it, vi } from "vitest";

import { aiClassDoorsOpen, isAiClassSession, openAiClass } from "./ai-class";

describe("AI class sessions", () => {
  it("are told by their link type alone", () => {
    expect(isAiClassSession("ai_class")).toBe(true);
    for (const other of ["bbb", "BBB_MEETING", "zoom", "other", "", null, undefined]) expect(isAiClassSession(other)).toBe(false);
  });

  it("offer Join from ten minutes before the start", () => {
    const start = new Date("2027-01-04T10:00:00Z");
    expect(aiClassDoorsOpen(start, new Date("2027-01-04T09:49:59Z"))).toBe(false);
    expect(aiClassDoorsOpen(start, new Date("2027-01-04T09:50:00Z"))).toBe(true);
    expect(aiClassDoorsOpen(start, new Date("2027-01-04T10:30:00Z"))).toBe(true);
  });

  it("open on their own screen", () => {
    const navigate = vi.fn();
    openAiClass(navigate, { schedule_id: "sch", session_id: "ses" });
    expect(navigate).toHaveBeenCalledWith({ to: "/study-library/live-class/ai-class", search: { scheduleId: "sch", sessionId: "ses" } });
  });
});
