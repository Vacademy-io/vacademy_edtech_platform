import { describe, expect, it } from "vitest";
import type { Slide } from "@/hooks/study-library/use-slides";
import { isMaterial, listedSlides, moduleGroups, resolveView, slideLock, type OutlineData } from "./outline-model";

const chapter = (id: string) => ({ id, chapter_name: id });
const mod = (id: string, name: string, chapters: string[]) => ({
  module: { id, module_name: name },
  chapters: chapters.map(chapter),
});
const evaluation = (state: { isLocked?: boolean; isHidden?: boolean; unlockMessage?: string }) =>
  ({ isLocked: false, isHidden: false, ...state }) as never;

const course = (over: Partial<OutlineData> = {}): OutlineData =>
  ({
    depth: 5,
    flat: false,
    subjects: [
      { id: "s1", subject_name: "Physics" },
      { id: "s2", subject_name: "Botany" },
    ],
    modulesBySubject: {
      s1: [mod("m1", "Mechanics", ["c1", "c2"]), mod("m2", "DEFAULT", ["c3"])],
      s2: [mod("m3", "Plants", ["c4"])],
    },
    subjectEvaluations: {},
    moduleEvaluations: {},
    chapterEvaluations: {},
    slideEvaluations: {},
    ...over,
  }) as unknown as OutlineData;

describe("moduleGroups", () => {
  it("numbers a subject's chapters across its modules and hides a placeholder's name", () => {
    const groups = moduleGroups(course(), "s1");
    expect(groups.flatMap((g) => g.chapters.map((c) => [c.chapter.id, c.number]))).toEqual([
      ["c1", 1],
      ["c2", 2],
      ["c3", 3],
    ]);
    expect(groups.map((g) => g.named)).toEqual([true, false]);
  });
  it("leaves out what is hidden and keeps what is locked, with the reason", () => {
    const groups = moduleGroups(
      course({
        chapterEvaluations: {
          c1: evaluation({ isHidden: true }),
          c2: evaluation({ isLocked: true, unlockMessage: "Opens on Monday" }),
        },
      }),
      "s1",
    );
    expect(groups[0]!.chapters).toHaveLength(1);
    expect(groups[0]!.chapters[0]).toMatchObject({ locked: true, unlockMessage: "Opens on Monday", number: 1 });
  });
  it("locks every chapter of a locked module", () => {
    const groups = moduleGroups(course({ moduleEvaluations: { m1: evaluation({ isLocked: true }) } }), "s1");
    expect(groups[0]!.chapters.every((c) => c.locked)).toBe(true);
  });
});

describe("resolveView", () => {
  it("opens the course, a subject and a chapter", () => {
    expect(resolveView(course(), undefined)).toEqual({ level: "root" });
    expect(resolveView(course(), "s2")).toMatchObject({ level: "subject", subject: { id: "s2" } });
    expect(resolveView(course(), "c4")).toMatchObject({ level: "chapter", entry: { number: 1, subject: { id: "s2" } } });
  });
  it("opens nothing that is locked, hidden, or not in the course", () => {
    const locked = evaluation({ isLocked: true });
    const hidden = evaluation({ isHidden: true });
    expect(resolveView(course(), "elsewhere")).toBeNull();
    expect(resolveView(course({ chapterEvaluations: { c1: locked } }), "c1")).toBeNull();
    expect(resolveView(course({ chapterEvaluations: { c1: hidden } }), "c1")).toBeNull();
    expect(resolveView(course({ moduleEvaluations: { m1: locked } }), "c1")).toBeNull();
    // A chapter of a locked subject, by its own address.
    expect(resolveView(course({ subjectEvaluations: { s1: locked } }), "c1")).toBeNull();
    expect(resolveView(course({ subjectEvaluations: { s1: locked } }), "s1")).toBeNull();
  });
  it("has no subject level in a course without one", () => {
    expect(resolveView(course({ depth: 4 }), "s1")).toBeNull();
    expect(resolveView(course({ depth: 4 }), "c4")).toMatchObject({ level: "chapter", entry: { number: 4 } });
  });
});

describe("slides", () => {
  const slide = (id: string, source_type: string, type?: string) =>
    ({ id, source_type, document_slide: type ? { type } : null }) as unknown as Slide;
  it("follows each slide's own lock where the course reads it", () => {
    const data = course({
      slideEvaluations: { a: evaluation({ isHidden: true }), b: evaluation({ isLocked: true, unlockMessage: "Later" }) },
    });
    const all = [slide("a", "VIDEO"), slide("b", "VIDEO")];
    expect(listedSlides(data, all).map((s) => s.id)).toEqual(["b"]);
    const entry = moduleGroups(data, "s1")[0]!.chapters[0]!;
    expect(slideLock(data, entry, all[1]!)).toEqual({ locked: true, unlockMessage: "Later" });
    // Depths 3 and 4 read the chapter's lock only, as the other looks do.
    expect(listedSlides({ ...data, depth: 4 }, all)).toHaveLength(2);
  });
  it("counts documents as study material, and not videos or questions", () => {
    expect(isMaterial(slide("p", "DOCUMENT", "PDF"))).toBe(true);
    expect(isMaterial(slide("d", "DOCUMENT", "DOC"))).toBe(true);
    expect(isMaterial(slide("v", "VIDEO"))).toBe(false);
    expect(isMaterial(slide("q", "QUESTION"))).toBe(false);
  });
});
