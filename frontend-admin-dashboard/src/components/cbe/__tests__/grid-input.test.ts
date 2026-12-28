import { describe, expect, it } from "vitest";
import { formatNumber } from "../format";
import { canScroll, normaliseTypedNumber, wheelPixels } from "../grid-input";

describe("normaliseTypedNumber", () => {
  it("reads an accounting negative in brackets", () => {
    expect(normaliseTypedNumber("(30,000)")).toEqual({ text: "-30000", value: -30000, format: "#,##0;(#,##0)" });
    expect(normaliseTypedNumber("(30000)")).toEqual({ text: "-30000", value: -30000, format: "0;(0)" });
    expect(normaliseTypedNumber(" ( 1,250.50 ) ")).toEqual({
      text: "-1250.5",
      value: -1250.5,
      format: "#,##0.00;(#,##0.00)",
    });
    expect(normaliseTypedNumber("(1,20,000)")?.value).toBe(-120000);
  });

  it("keeps the bracket look when the cell is displayed", () => {
    const n = normaliseTypedNumber("(30,000)");
    expect(formatNumber(n!.value, n!.format)).toBe("(30,000)");
    expect(formatNumber(4500, n!.format)).toBe("4,500");
  });

  it("reads Indian digit grouping", () => {
    expect(normaliseTypedNumber("1,20,000")).toEqual({ text: "120000", value: 120000, format: "#,##0" });
    expect(normaliseTypedNumber("-12,34,567.5")).toEqual({ text: "-1234567.5", value: -1234567.5, format: "#,##0.0" });
  });

  it("leaves what the grid already reads, and text, alone", () => {
    for (const s of ["30,000", "30000", "-5000", "12.5%", "+ NCI", "(a)", "(30,00)", "(1,2)", "1,2,3", "=SUM(A1:A2)", "", "()"]) {
      expect(normaliseTypedNumber(s)).toBeNull();
    }
  });
});

describe("wheel", () => {
  it("converts lines and pages to pixels", () => {
    expect(wheelPixels({ deltaX: 0, deltaY: 3, deltaMode: 1, shiftKey: false }, 20, 400)).toEqual({ dx: 0, dy: 60 });
    expect(wheelPixels({ deltaX: 0, deltaY: 1, deltaMode: 2, shiftKey: false }, 20, 400)).toEqual({ dx: 0, dy: 400 });
    expect(wheelPixels({ deltaX: 5, deltaY: 100, deltaMode: 0, shiftKey: false }, 20, 400)).toEqual({ dx: 5, dy: 100 });
  });

  it("turns Shift + wheel into a sideways scroll", () => {
    expect(wheelPixels({ deltaX: 0, deltaY: 100, deltaMode: 0, shiftKey: true }, 20, 400)).toEqual({ dx: 100, dy: 0 });
    // A trackpad that already sends deltaX keeps it.
    expect(wheelPixels({ deltaX: 40, deltaY: 0, deltaMode: 0, shiftKey: true }, 20, 400)).toEqual({ dx: 40, dy: 0 });
  });

  it("knows when a scroll box is at its edge", () => {
    expect(canScroll(0, 400, 2000, -50)).toBe(false);
    expect(canScroll(0, 400, 2000, 50)).toBe(true);
    expect(canScroll(1600, 400, 2000, 50)).toBe(false);
    expect(canScroll(1600, 400, 2000, -50)).toBe(true);
    expect(canScroll(0, 400, 300, 50)).toBe(false);
  });
});
