import { describe, expect, it } from "vitest";
import { formatNumber } from "../format";
import {
  canScroll,
  canStartPointing,
  isPointKey,
  normaliseTypedNumber,
  pointRef,
  stepCell,
  wheelPixels,
} from "../grid-input";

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

describe("point mode", () => {
  it("starts after an operator or an opening bracket", () => {
    for (const s of ["=", "=A1+", "=SUM(", "=B2*", "=MAX(A1,", "=A1 - "]) expect(canStartPointing(s)).toBe(true);
    for (const s of ["=A1", "=SUM(A1:A2)", "A1+", "", "=12"]) expect(canStartPointing(s)).toBe(false);
  });

  it("knows the arrow keys", () => {
    expect(isPointKey("ArrowUp")).toBe(true);
    expect(isPointKey("Enter")).toBe(false);
  });

  it("steps inside the sheet", () => {
    expect(stepCell({ r: 0, c: 0 }, "ArrowUp", 99, 25)).toEqual({ r: 0, c: 0 });
    expect(stepCell({ r: 0, c: 0 }, "ArrowLeft", 99, 25)).toEqual({ r: 0, c: 0 });
    expect(stepCell({ r: 4, c: 2 }, "ArrowDown", 99, 25)).toEqual({ r: 5, c: 2 });
    expect(stepCell({ r: 99, c: 25 }, "ArrowRight", 99, 25)).toEqual({ r: 99, c: 25 });
  });

  it("writes a cell or a normalised range", () => {
    expect(pointRef({ r: 2, c: 1 }, { r: 2, c: 1 })).toBe("B3");
    expect(pointRef({ r: 4, c: 2 }, { r: 2, c: 1 })).toBe("B3:C5");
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
