import { describe, expect, it } from "vitest";
import { canScroll, wheelPixels } from "../grid-input";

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
