import { describe, expect, it } from "vitest";
import { contrastRatio } from "@/lib/colour/contrast";
import {
  COACH_ACCENT_CONTRAST,
  COACH_HEADER_CONTRAST,
  COACH_INK_CONTRAST,
  coachingBrandColours,
} from "./brand-colours";
import { levelCode, monogram } from "./coaching-code";

const WHITE = "#ffffff"; // design-lint-ignore: test data

describe("coachingBrandColours", () => {
  it("reads on its own grounds for every brand", () => {
    for (let r = 0; r <= 255; r += 51) {
      for (let g = 0; g <= 255; g += 51) {
        for (let b = 0; b <= 255; b += 51) {
          const brand = `#${[r, g, b].map((v) => v.toString(16).padStart(2, "0")).join("")}`;
          const c = coachingBrandColours(brand)!;
          expect(contrastRatio(c.header, WHITE), `${brand} header`).toBeGreaterThanOrEqual(COACH_HEADER_CONTRAST);
          expect(contrastRatio(c.ink, c.soft), `${brand} ink on soft`).toBeGreaterThanOrEqual(COACH_INK_CONTRAST);
          expect(contrastRatio(c.ink, WHITE), `${brand} ink on white`).toBeGreaterThanOrEqual(COACH_INK_CONTRAST);
          expect(contrastRatio(c.headerAccent, c.header), `${brand} accent`).toBeGreaterThanOrEqual(COACH_ACCENT_CONTRAST);
        }
      }
    }
  });

  it("gives an orange or a yellow brand the navy header, and no other", () => {
    const navy = coachingBrandColours("#ed7424")!.header; // design-lint-ignore: test data
    expect(coachingBrandColours("#f7d774")!.header).toBe(navy); // design-lint-ignore: test data
    // Red, teal, violet, grey, green.
    for (const other of ["#b91c1c", "#0f766e", "#5a4bda", "#808080", "#65a30d"]) { // design-lint-ignore: test data
      expect(coachingBrandColours(other)!.header).not.toBe(navy);
    }
  });

  it("answers nothing for a colour it cannot read", () => {
    expect(coachingBrandColours("nonsense")).toBeNull();
    expect(coachingBrandColours(null)).toBeNull();
  });
});

describe("monogram", () => {
  it("takes two letters of one word and the initials of two", () => {
    expect(monogram("Physics")).toBe("Ph");
    expect(monogram("organic chemistry part 2")).toBe("OC");
    expect(monogram("Banking - IBPS PO")).toBe("BI");
    expect(monogram("X")).toBe("X");
  });
  it("keeps a Hindi letter with its vowel sign", () => {
    expect(monogram("हिन्दी")).toMatch(/^हि/);
  });
  it("has something to draw for an empty name", () => {
    expect(monogram("  ")).toBe("•");
    expect(monogram(undefined)).toBe("•");
  });
});

describe("levelCode", () => {
  it("takes its letters from the institute's own word", () => {
    expect(levelCode("Chapter", 1)).toBe("CH - 01");
    expect(levelCode("Unit", 12)).toBe("UN - 12");
    expect(levelCode("SM", 3)).toBe("SM - 03");
  });
  it("keeps a word of another script whole", () => {
    expect(levelCode("अध्याय", 2)).toBe("अध्याय 02");
  });
});
