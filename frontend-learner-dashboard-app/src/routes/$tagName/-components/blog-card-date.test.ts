// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { formatDate } from "./components/BlogCard";

describe("formatDate", () => {
  it("writes the date as toLocaleDateString did, per language", () => {
    const iso = "2026-12-05T10:00:00Z";
    for (const locale of ["en", "hi", "ar", "fr", "en"]) {
      const before = new Date(iso).toLocaleDateString(locale, { year: "numeric", month: "short", day: "numeric" });
      expect(formatDate(iso, locale)).toBe(before);
    }
    expect([formatDate(null, "en"), formatDate("not a date", "en")]).toEqual(["", ""]);
  });
});
