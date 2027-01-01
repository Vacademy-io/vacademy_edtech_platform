import { describe, expect, it } from "vitest";
import { isWatermarkOn, watermarkFromRaw, watermarkStyleFor, watermarkText } from "./slide-watermark";
import { isCaptureBlocked, isLessonPath } from "./screen-capture-protection";

describe("watermark text", () => {
  it("shows the name and only the last 4 digits", () => {
    const text = watermarkText({ full_name: "Asha Verma", mobile_number: "+91 98765 43210" });
    expect(text).toBe("Asha Verma · ••3210");
    expect(text).not.toContain("98765");
  });
  it("falls back to the username without a usable phone, and to nothing without a person", () => {
    expect(watermarkText({ full_name: "Asha", mobile_number: "", username: "asha1" })).toBe("Asha · asha1");
    expect(watermarkText({ full_name: "Asha", mobile_number: "123" })).toBe("Asha");
    expect(watermarkText({ full_name: "Asha", username: "919876543210" })).toBe("Asha · ••3210");
    expect(watermarkText({ full_name: "Asha", username: "asha.verma@example.com" })).toBe("Asha · asha.verma");
    expect(watermarkText(null)).toBe("");
  });
});

describe("watermark setting", () => {
  it("is on for learners by default and off for staff", () => {
    expect(isWatermarkOn(null, ["STUDENT"])).toBe(true);
    expect(isWatermarkOn(null, ["TEACHER"])).toBe(false);
    expect(isWatermarkOn(null, ["STUDENT", "ADMIN"])).toBe(false);
    expect(isWatermarkOn(null, [])).toBe(false);
  });
  it("follows what the institute saved", () => {
    const off = watermarkFromRaw(
      JSON.stringify({ setting: { SLIDE_WATERMARK_SETTING: { data: { roles: { LEARNER: { enabled: false } } } } } })
    );
    expect(isWatermarkOn(off, ["STUDENT"])).toBe(false);
    expect(watermarkFromRaw("not json")).toBeNull();
  });
  it("marks videos and documents, not slides the learner works in", () => {
    expect(watermarkStyleFor("VIDEO", null)).toBe("moving");
    expect(watermarkStyleFor("DOCUMENT", "PDF")).toBe("tiled");
    expect(watermarkStyleFor("DOCUMENT", "CODE")).toBeNull();
    expect(watermarkStyleFor("QUIZ", null)).toBeNull();
  });
});

describe("screenshot block default", () => {
  it("covers learners in the apps, only while a lesson is open, never in the browser", () => {
    expect(isCaptureBlocked(null, ["STUDENT"], "mobile", true)).toBe(true);
    expect(isCaptureBlocked(null, ["STUDENT"], "desktop", true)).toBe(true);
    expect(isCaptureBlocked(null, ["STUDENT"], "mobile", false)).toBe(false);
    expect(isCaptureBlocked(null, ["STUDENT"], "web", true)).toBe(false);
    expect(isCaptureBlocked(null, ["TEACHER"], "mobile", true)).toBe(false);
  });
  it("keeps what an institute already saved", () => {
    const whole = { roles: { LEARNER: { enabled: true } } };
    expect(isCaptureBlocked(whole, ["STUDENT"], "web", false)).toBe(true);
    expect(isCaptureBlocked({ roles: { LEARNER: { enabled: false } } }, ["STUDENT"], "mobile", true)).toBe(false);
    const other = { roles: { TEACHER: { enabled: true } } };
    expect(isCaptureBlocked(other, ["STUDENT"], "mobile", true)).toBe(true);
  });
  it("knows a lesson page", () => {
    expect(isLessonPath("/study-library/courses/course-details/subjects/modules/chapters/slides/")).toBe(true);
    expect(isLessonPath("/dashboard")).toBe(false);
  });
});
