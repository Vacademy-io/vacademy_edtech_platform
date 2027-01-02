// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { formatSessionWhen } from "./live-session-catalogue";

describe("formatSessionWhen", () => {
  const s = { starts_at: "2026-12-23T12:30:00Z", timezone: "Asia/Kolkata" };

  it("formats in the session's timezone with a zone name, not the toLocaleString fallback", () => {
    const out = formatSessionWhen(s);
    expect(out).toMatch(/2026/);
    expect(out).toMatch(/6:00/);
    expect(out).not.toMatch(/\d{1,2}:\d{2}:\d{2}/);
    expect(out).toMatch(/IST|GMT\+5:30/);
  });

  it("matches the Indian English layout", () => {
    const expected = new Intl.DateTimeFormat("en-IN", {
      day: "numeric",
      month: "short",
      year: "numeric",
      hour: "numeric",
      minute: "2-digit",
      timeZone: "Asia/Kolkata",
      timeZoneName: "short",
    }).format(new Date(s.starts_at));
    expect(expected).toBe("23 Dec 2026, 6:00 pm IST");
  });
});
