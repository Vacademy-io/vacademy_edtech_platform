import { describe, expect, it } from "vitest";
import {
  coveredInfo,
  coveredProgressPercent,
  formatTaughtDay,
  parseTaughtAt,
} from "./class-notes-progress";

describe("coveredInfo", () => {
  it("shows 1-based slide numbers", () => {
    expect(coveredInfo(19, 30)).toEqual({ slideNo: 20, total: 30 });
    expect(coveredInfo(0, 30)).toEqual({ slideNo: 1, total: 30 });
  });

  it("prefers the open deck's slide count and never exceeds it", () => {
    expect(coveredInfo(19, 30, 25)).toEqual({ slideNo: 20, total: 25 });
    expect(coveredInfo(29, 30, 12)).toEqual({ slideNo: 12, total: 12 });
  });

  it("returns null for unusable numbers", () => {
    expect(coveredInfo(null, 30)).toBeNull();
    expect(coveredInfo(-1, 30)).toBeNull();
    expect(coveredInfo("3", 30)).toBeNull();
    expect(coveredInfo(3, null)).toBeNull();
    expect(coveredInfo(3, 0)).toBeNull();
  });
});

describe("coveredProgressPercent", () => {
  // 3 slides with 2, 1 and 3 build steps → flat steps 0..5.
  const steps = [0, 0, 1, 2, 2, 2];

  it("points at the last build step of the covered slide", () => {
    expect(coveredProgressPercent(steps, 0)).toBeCloseTo(20);
    expect(coveredProgressPercent(steps, 1)).toBeCloseTo(40);
    expect(coveredProgressPercent(steps, 2)).toBe(100);
  });

  it("clamps a covered slide beyond the deck to the end", () => {
    expect(coveredProgressPercent(steps, 99)).toBe(100);
  });

  it("returns null when there is nothing to mark", () => {
    expect(coveredProgressPercent([], 0)).toBeNull();
    expect(coveredProgressPercent(steps, -1)).toBeNull();
    expect(coveredProgressPercent(steps, Number.NaN)).toBeNull();
  });

  it("handles a single-step deck", () => {
    expect(coveredProgressPercent([0], 0)).toBe(100);
  });
});

describe("parseTaughtAt / formatTaughtDay", () => {
  it("reads ISO strings, zone-less strings as UTC, and epoch millis", () => {
    expect(parseTaughtAt("2026-11-28T10:00:00Z")?.toISOString()).toBe("2026-11-28T10:00:00.000Z");
    expect(parseTaughtAt("2026-11-28T10:00:00.123")?.toISOString()).toBe(
      "2026-11-28T10:00:00.123Z"
    );
    expect(parseTaughtAt("2026-11-28 10:00:00")?.toISOString()).toBe("2026-11-28T10:00:00.000Z");
    expect(parseTaughtAt("2026-11-28T15:30:00+05:30")?.toISOString()).toBe(
      "2026-11-28T10:00:00.000Z"
    );
    expect(parseTaughtAt(Date.UTC(2026, 10, 28))?.toISOString()).toBe("2026-11-28T00:00:00.000Z");
  });

  it("returns null for anything else", () => {
    for (const raw of [null, undefined, "", "soon", {}, Number.NaN]) {
      expect(parseTaughtAt(raw)).toBeNull();
    }
  });

  it("formats a short day, with the year only when it differs", () => {
    const day = new Date(2026, 10, 28, 12);
    expect(formatTaughtDay(day, "en-GB", new Date(2026, 11, 1))).toBe("28 Nov");
    expect(formatTaughtDay(day, "en-GB", new Date(2027, 0, 5))).toBe("28 Nov 2026");
    expect(() => formatTaughtDay(day, "not a locale", day)).not.toThrow();
  });
});
