import { describe, expect, it } from "vitest";
import {
  MAX_INK_CANVAS_PIXELS,
  cappedPixelRatio,
  inkBoxForLayer,
  quarterTurn,
} from "./pdf-ink-geometry";

describe("quarterTurn", () => {
  it("normalises quarter turns, including negative and beyond a full turn", () => {
    expect(quarterTurn(0)).toBe(0);
    expect(quarterTurn(90)).toBe(90);
    expect(quarterTurn(-90)).toBe(270);
    expect(quarterTurn(450)).toBe(90);
    expect(quarterTurn(360)).toBe(0);
    expect(quarterTurn(-180)).toBe(180);
  });

  it("rejects anything else", () => {
    for (const bad of [45, Number.NaN, Infinity, "90", null, undefined]) {
      expect(quarterTurn(bad)).toBeNull();
    }
  });
});

describe("inkBoxForLayer", () => {
  it("fills the layer when the page is not turned", () => {
    expect(inkBoxForLayer(600, 800, 0)).toEqual({
      left: 0,
      top: 0,
      width: 600,
      height: 800,
      rotate: 0,
    });
    expect(inkBoxForLayer(600, 800, 180)).toMatchObject({ left: 0, top: 0, width: 600, height: 800 });
  });

  it("keeps the unturned page size and the layer's centre on a quarter turn", () => {
    // A 600×800 page turned sideways is shown in an 800×600 layer.
    const box = inkBoxForLayer(800, 600, 90);
    expect(box).toEqual({ left: 100, top: -100, width: 600, height: 800, rotate: 90 });
    expect((box?.left ?? 0) + (box?.width ?? 0) / 2).toBe(400);
    expect((box?.top ?? 0) + (box?.height ?? 0) / 2).toBe(300);
    expect(inkBoxForLayer(800, 600, -90)?.rotate).toBe(270);
  });

  it("scales with zoom: same fractions, bigger box", () => {
    const small = inkBoxForLayer(300, 400, 0);
    const large = inkBoxForLayer(1200, 1600, 0);
    expect((large?.width ?? 0) / (small?.width ?? 1)).toBe(4);
    expect((large?.height ?? 0) / (small?.height ?? 1)).toBe(4);
  });

  it("returns null when there is nothing sensible to draw on", () => {
    expect(inkBoxForLayer(0, 800, 0)).toBeNull();
    expect(inkBoxForLayer(600, Number.NaN, 0)).toBeNull();
    expect(inkBoxForLayer(600, 800, 45)).toBeNull();
  });
});

describe("cappedPixelRatio", () => {
  it("keeps the device ratio for an ordinary page", () => {
    expect(cappedPixelRatio(800, 1100, 2)).toBe(2);
  });

  it("lowers it so a zoomed-in page stays within the pixel budget", () => {
    const ratio = cappedPixelRatio(4000, 5600, 3);
    expect(ratio).toBeLessThan(3);
    expect(4000 * ratio * 5600 * ratio).toBeLessThanOrEqual(MAX_INK_CANVAS_PIXELS + 1);
  });

  it("falls back to 1 for a bad device ratio", () => {
    expect(cappedPixelRatio(100, 100, Number.NaN)).toBe(1);
    expect(cappedPixelRatio(100, 100, 0)).toBe(1);
  });
});
