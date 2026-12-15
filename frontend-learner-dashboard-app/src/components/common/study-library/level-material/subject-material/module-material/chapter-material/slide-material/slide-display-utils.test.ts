/**
 * @vitest-environment jsdom
 */
import { describe, expect, it } from "vitest";
import type { Slide } from "@/hooks/study-library/use-slides";
import { computeDisplayTitles, humanizeTitle } from "./slide-display-utils";

describe("humanizeTitle", () => {
  it("keeps a mixed-case title exactly as the author wrote it", () => {
    expect(humanizeTitle("Chapter at a Glance")).toBe("Chapter at a Glance");
    expect(humanizeTitle("Extra Edge: ICD-10 and DSM-IV-TR")).toBe("Extra Edge: ICD-10 and DSM-IV-TR");
  });
  it("still tidies shouted and all-lowercase titles", () => {
    expect(humanizeTitle("INTRODUCTION")).not.toBe("INTRODUCTION");
    expect(humanizeTitle("cell division")).not.toBe("cell division");
  });
});

describe("computeDisplayTitles", () => {
  const titles = (...names: string[]) => {
    const slides = names.map((title, i) => ({ id: String(i), source_type: "QUIZ", title })) as unknown as Slide[];
    const out = computeDisplayTitles(slides, []);
    return names.map((_, i) => out.get(String(i)));
  };
  it("keeps a single word that two titles share", () => {
    expect(titles("Assessment (Subjective)", "Assessment Solutions")).toEqual([
      "Assessment (Subjective)",
      "Assessment Solutions",
    ]);
  });
  it("still drops a pasted heading", () => {
    expect(titles("The World of Science | Notes", "The World of Science | Doubt 01")).toEqual(["Notes", "Doubt 01"]);
  });
});
