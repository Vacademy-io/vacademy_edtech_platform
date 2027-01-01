import { describe, expect, it } from "vitest";
import { pushTarget } from "./push-target";

describe("pushTarget", () => {
  it("opens the page the server names", () => {
    expect(pushTarget({ type: "LIVE_CLASS", click_action: "/study-library/live-class" })).toBe("/study-library/live-class");
    expect(pushTarget({ event: "DOUBT_RESOLVED", click_action: "/dashboard?doubtId=d1" })).toBe("/dashboard?doubtId=d1");
  });
  it("keeps chats and daily tasks working without it", () => {
    expect(pushTarget({ type: "chat", conversationId: "a b" })).toBe("/chat?conversationId=a%20b");
    expect(pushTarget({ type: "ENGAGEMENT", slotId: "s1" })).toBe("/engagement?slot=s1");
    expect(pushTarget({ type: "student_report", path: "/my-reports/r1" })).toBe("/my-reports/r1");
  });
  it("never leaves the app", () => {
    for (const click_action of ["https://evil.test", "//evil.test", "/\\evil.test", "/a/../b", "/%2e%2e/b", "javascript:alert(1)", 5]) {
      expect(pushTarget({ click_action })).toBeNull();
    }
    expect(pushTarget(undefined)).toBeNull();
  });
});
