// @vitest-environment jsdom
import { beforeEach, describe, expect, it } from "vitest";
import { needsDetails, readGate, readVisitor, rememberLead, rememberOpened } from "./free-preview-gate";
import { lessonIdFromHash, withFreeLessonsPage } from "./free-preview-page";
import { bestFirstLesson, freeLessonLimitText } from "./FreeTag";
import { wholePhoneNumber } from "./FreeLessonDetailsForm";
import type { FreeLesson } from "./free-preview-api";
import type { CourseCatalogueData } from "../../-types/course-catalogue-types";

const lesson = (over: Partial<FreeLesson>): FreeLesson => ({ slide_id: "a", title: "A", kind: "VIDEO", ...over });

// Some Node versions put their own (disabled) localStorage over jsdom's.
const stored = new Map<string, string>();
Object.defineProperty(window, "localStorage", {
  configurable: true,
  value: { getItem: (k: string) => stored.get(k) ?? null, setItem: (k: string, v: string) => void stored.set(k, v) },
});

describe("when a visitor is asked for their details", () => {
  beforeEach(() => stored.clear());

  it("asks from the second lesson by default, and never again for a lesson already opened", () => {
    const gate = readGate({});
    expect(needsDetails(gate, readVisitor("i"), "a")).toBe(false);
    expect(rememberOpened("i", { id: "a", title: "A", url: "/a" })).toBe(true);
    expect(rememberOpened("i", { id: "a", title: "A", url: "/a" })).toBe(false);
    expect(needsDetails(gate, readVisitor("i"), "a")).toBe(false);
    expect(needsDetails(gate, readVisitor("i"), "b")).toBe(true);
    // Another institute's site starts afresh.
    expect(needsDetails(gate, readVisitor("j"), "b")).toBe(false);
  });

  it("stops asking once the details are saved, keeping the opened lessons", () => {
    rememberOpened("i", { id: "a", title: "A", url: "/a" });
    rememberLead("i", { audienceId: "list", mobileNumber: "+911234567890" });
    expect(needsDetails("second", readVisitor("i"), "b")).toBe(false);
    expect(needsDetails("first", readVisitor("i"), "b")).toBe(false);
    expect(readVisitor("i").opened).toHaveLength(1);
  });

  it("follows the site's setting", () => {
    expect(needsDetails(readGate({ freePreview: { gate: "first" } }), { opened: [] }, "a")).toBe(true);
    expect(needsDetails(readGate({ freePreview: { gate: "off" } }), { opened: [{ id: "a", title: "", url: "" }] }, "b")).toBe(false);
    expect(readGate({ freePreview: { gate: "nonsense" } })).toBe("second");
  });
});

describe("the built-in Free lessons page", () => {
  const site = (pages: unknown[]) => ({ pages }) as unknown as CourseCatalogueData;
  it("is added once and gives way to the admin's own page", () => {
    const added = withFreeLessonsPage(site([{ id: "home", route: "homepage" }]));
    expect(added.pages).toHaveLength(2);
    expect(withFreeLessonsPage(added).pages).toHaveLength(2);
    const own = site([{ id: "x", route: "/free-lessons" }]);
    expect(withFreeLessonsPage(own)).toBe(own);
  });
  it("reads the lesson of a shared link", () => {
    expect(lessonIdFromHash("#free=3c04ca79-ae8b")).toBe("3c04ca79-ae8b");
    expect(lessonIdFromHash("#content")).toBeNull();
  });
});

describe("what a free lesson says", () => {
  const t = ((key: string, o: { count?: number; total?: number }) => `${key}:${o?.count}${o?.total ? `/${o.total}` : ""}`) as never;
  it("names the limit only when it cuts the lesson", () => {
    expect(freeLessonLimitText(t, lesson({ limit_value: 10, duration_millis: 4_671_000 }))).toBe("freePreview.firstMinutes:10");
    expect(freeLessonLimitText(t, lesson({ limit_value: 10, duration_millis: 300_000 }))).toBe("");
    expect(freeLessonLimitText(t, lesson({ kind: "PDF", limit_value: 10, total_pages: 84 }))).toBe("freePreview.firstPagesOf:10/84");
    expect(freeLessonLimitText(t, lesson({ kind: "PDF", total_pages: 84 }))).toBe("");
  });
  it("offers a video first", () => {
    const pdf = lesson({ slide_id: "p", kind: "PDF" });
    expect(bestFirstLesson([pdf, lesson({ slide_id: "v" })])?.slide_id).toBe("v");
    expect(bestFirstLesson([pdf])?.slide_id).toBe("p");
  });
});

describe("a phone number filled in one go", () => {
  it("keeps autofilled and pasted numbers and leaves typing alone", () => {
    expect(wholePhoneNumber("9876543210", "91")).toBe("919876543210");
    expect(wholePhoneNumber("098765 43210", "91")).toBe("919876543210");
    expect(wholePhoneNumber("9198765432", "91")).toBe("919198765432");
    expect(wholePhoneNumber("+971 50 123 4567", "91")).toBe("971501234567");
    expect(wholePhoneNumber("+91 98765-4321", "91")).toBeNull();
    expect(wholePhoneNumber("+9", "91")).toBeNull();
  });
});
